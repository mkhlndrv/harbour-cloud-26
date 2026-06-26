package space.harbour.cloud.orders;

import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.failure.ApplicationFailure;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import space.harbour.cloud.payments.CoffeeType;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drives every required failure scenario (F1-F6) through the real workflow on
 * Temporal's in-memory, time-skipping test environment. Timers (substitution
 * deadline, brew SLA, pickup expiry) fast-forward automatically; signals stand
 * in for the barista and the customer; a fake activities implementation injects
 * the failures.
 */
class OrderWorkflowTest {

	private TestWorkflowEnvironment env;

	@AfterEach
	void tearDown() {
		if (env != null) {
			env.close();
		}
	}

	/** Build the env + worker and return an unstarted workflow stub. */
	private OrderWorkflow newOrder(FakeActivities activities) {
		env = TestWorkflowEnvironment.newInstance();
		Worker worker = env.newWorker(OrderWorkflow.TASK_QUEUE);
		worker.registerWorkflowImplementationTypes(OrderWorkflowImpl.class);
		worker.registerActivitiesImplementations(activities);
		env.start();
		return env.getWorkflowClient().newWorkflowStub(
				OrderWorkflow.class,
				WorkflowOptions.newBuilder()
						.setTaskQueue(OrderWorkflow.TASK_QUEUE)
						.setWorkflowId("order-" + UUID.randomUUID())
						.build());
	}

	private void begin(OrderWorkflow workflow, OrderRequest request) {
		WorkflowClient.start(workflow::placeOrder, request);
	}

	/** Convenience for tests that don't need to schedule signals at a set time. */
	private OrderWorkflow start(FakeActivities activities, OrderRequest request) {
		OrderWorkflow workflow = newOrder(activities);
		begin(workflow, request);
		return workflow;
	}

	private static OrderResult result(OrderWorkflow workflow) {
		return WorkflowStub.fromTyped(workflow).getResult(OrderResult.class);
	}

	private static OrderRequest order(CoffeeType... drinks) {
		List<OrderRequest.LineItem> items = java.util.Arrays.stream(drinks)
				.map(d -> new OrderRequest.LineItem(d, 1)).toList();
		return new OrderRequest("store-london-01", items, "GBP", "card-saved-1", "card-123");
	}

	// ---------------------------------------------------------------- F1

	@Test
	@DisplayName("F1: payment times out repeatedly then succeeds — retried, charged exactly once")
	void f1_paymentRetriesThenSucceeds() {
		FakeActivities acts = new FakeActivities();
		acts.failPaymentTimes = 3; // three transient timeouts, then success

		OrderWorkflow workflow = start(acts, order(CoffeeType.LATTE, CoffeeType.COLD_BREW));
		workflow.drinkReady(0);
		workflow.drinkReady(1);
		workflow.customerCollected();

		OrderResult result = result(workflow);

		assertEquals(OrderStatus.COMPLETED, result.finalStatus());
		assertEquals(4, acts.takePaymentCalls.get(), "3 failures + 1 success");
		// every attempt used the same idempotency key => the idempotent Payments API
		// records exactly one charge no matter how many times we retry.
		assertEquals(WorkflowStub.fromTyped(workflow).getExecution().getWorkflowId(),
				acts.lastIdempotencyKey.get());
		assertTrue(acts.loyaltyPoints.get() > 0, "loyalty accrued on completion");
	}

	// ---------------------------------------------------------------- F2

	@Test
	@DisplayName("F2: payment permanently declined — inventory released, FAILED, no loyalty")
	void f2_paymentDeclined() {
		FakeActivities acts = new FakeActivities();
		acts.declinePayment = true;

		OrderResult result = result(start(acts, order(CoffeeType.LATTE)));

		assertEquals(OrderStatus.FAILED, result.finalStatus());
		assertEquals(1, acts.takePaymentCalls.get(), "a hard decline is not retried");
		assertTrue(acts.inventoryReleased, "reserved inventory was released");
		assertNull(result.paymentId(), "no charge stands");
		assertEquals(0, acts.loyaltyPoints.get(), "no loyalty on a failed order");
	}

	// ---------------------------------------------------------------- F3

	@Test
	@DisplayName("F3: out of stock + customer declines substitution — cancelled")
	void f3_outOfStock_declined() {
		FakeActivities acts = new FakeActivities();
		acts.outOfStock = CoffeeType.COLD_BREW;

		OrderWorkflow workflow = newOrder(acts);
		// decline well within the 2-minute substitution deadline
		env.registerDelayedCallback(Duration.ofSeconds(30), () -> workflow.substitutionResponse(false));
		begin(workflow, order(CoffeeType.LATTE, CoffeeType.COLD_BREW));

		OrderResult result = result(workflow);
		assertEquals(OrderStatus.CANCELLED, result.finalStatus());
		assertEquals(0, acts.takePaymentCalls.get(), "never charged");
	}

	@Test
	@DisplayName("F3: out of stock + no response before the deadline — cancelled (timer)")
	void f3_outOfStock_timeout() {
		FakeActivities acts = new FakeActivities();
		acts.outOfStock = CoffeeType.COLD_BREW;

		// no substitutionResponse signal -> the deadline timer fires (time-skipped)
		OrderResult result = result(start(acts, order(CoffeeType.LATTE, CoffeeType.COLD_BREW)));

		assertEquals(OrderStatus.CANCELLED, result.finalStatus());
		assertEquals(0, acts.takePaymentCalls.get());
	}

	@Test
	@DisplayName("F3: out of stock + customer accepts substitution — order completes")
	void f3_outOfStock_accepted() {
		FakeActivities acts = new FakeActivities();
		acts.outOfStock = CoffeeType.COLD_BREW; // AMERICANO substitute is in stock

		OrderWorkflow workflow = newOrder(acts);
		env.registerDelayedCallback(Duration.ofSeconds(30), () -> workflow.substitutionResponse(true));
		begin(workflow, order(CoffeeType.LATTE, CoffeeType.COLD_BREW));
		workflow.drinkReady(0); // buffered until brewing begins
		workflow.drinkReady(1);
		workflow.customerCollected();

		OrderResult result = result(workflow);
		assertEquals(OrderStatus.COMPLETED, result.finalStatus());
		assertEquals(1, acts.takePaymentCalls.get());
	}

	// ---------------------------------------------------------------- F4

	@Test
	@DisplayName("F4: customer cancels after payment, before drinks are made — refund + release")
	void f4_cancelBeforeDrinksMade() {
		FakeActivities acts = new FakeActivities();

		OrderWorkflow workflow = newOrder(acts);
		// cancel once the order is paid and brewing — well before the 10-min brew SLA.
		// (validate/reserve/pay are activities, so the workflow reaches BREWING at
		// virtual time 0; firing at +1s guarantees "after payment, before drinks made".)
		env.registerDelayedCallback(Duration.ofSeconds(1), workflow::cancel);
		begin(workflow, order(CoffeeType.LATTE, CoffeeType.COLD_BREW));

		OrderResult result = result(workflow);
		assertEquals(OrderStatus.CANCELLED, result.finalStatus());
		assertTrue(acts.paymentRefunded, "payment refunded");
		assertTrue(acts.inventoryReleased, "inventory released (drinks not yet made)");
		assertEquals(0, acts.loyaltyPoints.get());
	}

	// ---------------------------------------------------------------- F5

	@Test
	@DisplayName("F5: customer never collects — pickup timer fires, ABANDONED + refund")
	void f5_neverCollected() {
		FakeActivities acts = new FakeActivities();

		OrderWorkflow workflow = start(acts, order(CoffeeType.LATTE, CoffeeType.COLD_BREW));
		workflow.drinkReady(0);
		workflow.drinkReady(1);
		// no customerCollected -> pickup-expiry timer fires (time-skipped)

		OrderResult result = result(workflow);
		assertEquals(OrderStatus.ABANDONED, result.finalStatus());
		assertTrue(acts.paymentRefunded, "refunded per waste policy");
		assertFalse(acts.inventoryReleased, "drinks were made -> wasted, not released");
	}

	// ---------------------------------------------------------------- F6

	@Test
	@DisplayName("F6: payment idempotency guarantees no double charge across re-execution")
	void f6_noDoubleChargeAcrossRetries() {
		// A worker crash re-executes the payment activity on resume. F1 already
		// exercises repeated takePayment calls; here we assert the property that
		// makes a crash safe: the idempotency key is identical on every attempt,
		// so the idempotent Payments API never records a second charge.
		FakeActivities acts = new FakeActivities();
		acts.failPaymentTimes = 2;

		OrderWorkflow workflow = start(acts, order(CoffeeType.LATTE));
		workflow.drinkReady(0);
		workflow.customerCollected();

		OrderResult result = result(workflow);
		assertEquals(OrderStatus.COMPLETED, result.finalStatus());
		assertEquals(3, acts.takePaymentCalls.get());
		assertEquals(1, acts.distinctIdempotencyKeys.size(), "exactly one logical charge");
	}

	// ---------------------------------------------------------------- happy path

	@Test
	@DisplayName("Happy path: placed -> paid -> ready -> collected -> completed")
	void happyPath() {
		FakeActivities acts = new FakeActivities();

		OrderWorkflow workflow = start(acts, order(CoffeeType.LATTE, CoffeeType.LATTE, CoffeeType.COLD_BREW));
		workflow.drinkReady(0);
		workflow.drinkReady(1);
		workflow.drinkReady(2);
		workflow.customerCollected();

		OrderResult result = result(workflow);
		assertEquals(OrderStatus.COMPLETED, result.finalStatus());
		assertEquals(1, acts.takePaymentCalls.get());
		assertTrue(acts.loyaltyPoints.get() > 0);
	}

	// ---- fake activities: in-memory, configurable failure injection ----

	static final class FakeActivities implements OrderActivities {
		// config
		int failPaymentTimes = 0;
		boolean declinePayment = false;
		CoffeeType outOfStock = null;
		// observations
		final AtomicInteger takePaymentCalls = new AtomicInteger();
		final AtomicReference<String> lastIdempotencyKey = new AtomicReference<>();
		final java.util.Set<String> distinctIdempotencyKeys =
				java.util.concurrent.ConcurrentHashMap.newKeySet();
		final AtomicInteger loyaltyPoints = new AtomicInteger();
		volatile boolean inventoryReleased = false;
		volatile boolean paymentRefunded = false;

		@Override
		public PriceResult validateAndPrice(OrderRequest request) {
			BigDecimal total = BigDecimal.valueOf(request.totalDrinks()).multiply(new BigDecimal("3.50"));
			return new PriceResult(total, request.currency());
		}

		@Override
		public Reservation reserveInventory(ReserveCommand command) {
			for (OrderRequest.LineItem item : command.items()) {
				if (item.coffeeType() == outOfStock) {
					throw ApplicationFailure.newNonRetryableFailure(
							"out of stock: " + item.coffeeType(), TYPE_OUT_OF_STOCK,
							item.coffeeType().name());
				}
			}
			return new Reservation("rsv-test");
		}

		@Override
		public void releaseInventory(String reservationId) {
			inventoryReleased = true;
		}

		@Override
		public ChargeResult takePayment(ChargeCommand command) {
			takePaymentCalls.incrementAndGet();
			lastIdempotencyKey.set(command.idempotencyKey());
			distinctIdempotencyKeys.add(command.idempotencyKey());
			if (declinePayment) {
				throw ApplicationFailure.newNonRetryableFailure(
						"card declined", TYPE_PAYMENT_DECLINED);
			}
			if (takePaymentCalls.get() <= failPaymentTimes) {
				throw new RuntimeException("simulated payment timeout"); // retryable
			}
			return new ChargeResult("pay-" + command.idempotencyKey(), false);
		}

		@Override
		public void refundPayment(String paymentId) {
			paymentRefunded = true;
		}

		@Override
		public void notifyCustomer(String orderId, String message) {
			// no-op in tests
		}

		@Override
		public void accrueLoyalty(String loyaltyCardId, int points) {
			loyaltyPoints.addAndGet(points);
		}
	}
}
