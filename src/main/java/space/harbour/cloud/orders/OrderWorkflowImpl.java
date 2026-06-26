package space.harbour.cloud.orders;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.workflow.Workflow;
import space.harbour.cloud.payments.CoffeeType;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * The order-ahead state machine. All decisions live here; all side effects are
 * activities. The only inputs from the outside world are the workflow argument,
 * signals, and timers — which is what makes this deterministic and replayable
 * (and therefore crash-safe, scenario F6).
 */
public class OrderWorkflowImpl implements OrderWorkflow {

	// General activities: bounded retries, business failures are non-retryable
	// (the activity throws them as non-retryable ApplicationFailures).
	private final OrderActivities activities = Workflow.newActivityStub(
			OrderActivities.class,
			ActivityOptions.newBuilder()
					.setStartToCloseTimeout(Duration.ofSeconds(10))
					.setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(5).build())
					.build());

	// Payment gets its own stub: longer total budget and explicit backoff so a
	// flapping Payments API (F1) is retried, while a declined card (F2) is not
	// (it is thrown as a non-retryable PaymentDeclined failure).
	private final OrderActivities payment = Workflow.newActivityStub(
			OrderActivities.class,
			ActivityOptions.newBuilder()
					.setStartToCloseTimeout(Duration.ofSeconds(8))
					.setRetryOptions(RetryOptions.newBuilder()
							.setInitialInterval(Duration.ofSeconds(1))
							.setBackoffCoefficient(2.0)
							.setMaximumInterval(Duration.ofSeconds(20))
							.setMaximumAttempts(6)
							.build())
					.build());

	// ---- mutable state (the single source of truth for this order) ----
	private OrderStatus status = OrderStatus.PLACED;
	private String note = "order placed";
	private String paymentId;
	private String reservationId;
	private int drinksTotal;
	private final TreeSet<Integer> readyDrinks = new TreeSet<>();
	private boolean baristaStarted;
	private boolean collected;
	private boolean cancelRequested;
	private Boolean substitutionAccepted;
	private boolean escalated;
	private boolean drinksMade;
	private List<OrderRequest.LineItem> items;

	@Override
	public OrderResult placeOrder(OrderRequest request) {
		this.items = new ArrayList<>(request.items());
		this.drinksTotal = request.totalDrinks();

		try {
			// 1. validate & price
			OrderActivities.PriceResult priced = activities.validateAndPrice(request);
			transition(OrderStatus.VALIDATED,
					"validated & priced: " + priced.total() + " " + priced.currency());
			ensureNotCancelled();

			// 2. reserve inventory (with a substitution offer if something is out)
			reserveInventoryWithSubstitution(request);
			transition(OrderStatus.INVENTORY_RESERVED, "inventory reserved");
			ensureNotCancelled();

			// 3. take payment — idempotent (key = workflow id) so retries never double-charge
			String idempotencyKey = Workflow.getInfo().getWorkflowId();
			OrderActivities.ChargeResult charge = payment.takePayment(new OrderActivities.ChargeCommand(
					request.storeId(), idempotencyKey, items.get(0).coffeeType(),
					priced.total(), priced.currency(), request.loyaltyCardId(), request.savedCardId()));
			this.paymentId = charge.paymentId();
			transition(OrderStatus.PAID, "payment taken: " + paymentId);
			ensureNotCancelled(); // F4: cancel after payment -> refund path

			// 4. hand to barista; brew with an SLA that escalates if too slow
			brewWithSla(request);
			this.drinksMade = true;
			transition(OrderStatus.READY, "all drinks ready");

			// 5. notify ready
			activities.notifyCustomer(orderId(), "Ready for pickup!");

			// 6. wait for pickup, or abandon on expiry, or react to a late cancel
			boolean pickedUp = Workflow.await(PICKUP_TIMEOUT, () -> collected || cancelRequested);
			if (cancelRequested) {
				throw new CancelledSignal("cancelled after ready");
			}
			if (!pickedUp) {
				return abandon(); // F5
			}
			transition(OrderStatus.COLLECTED, "collected by customer");

			// accrue loyalty and close
			activities.accrueLoyalty(request.loyaltyCardId(), loyaltyPoints(priced.total()));
			transition(OrderStatus.COMPLETED, "loyalty accrued; order complete");
			return new OrderResult(OrderStatus.COMPLETED, paymentId, note);

		} catch (CancelledSignal cancel) {
			return handleCancellation(cancel.getMessage());
		} catch (ActivityFailure failure) {
			return handleActivityFailure(failure);
		}
	}

	// ---- step helpers ----

	private void reserveInventoryWithSubstitution(OrderRequest request) {
		while (true) {
			try {
				OrderActivities.Reservation reservation = activities.reserveInventory(
						new OrderActivities.ReserveCommand(request.storeId(), items));
				this.reservationId = reservation.reservationId();
				return;
			} catch (ActivityFailure failure) {
				ApplicationFailure outOfStock = asType(failure, OrderActivities.TYPE_OUT_OF_STOCK);
				if (outOfStock == null) {
					throw failure; // not a stock problem — let the outer handler deal with it
				}
				CoffeeType missing = CoffeeType.valueOf(outOfStock.getDetails().get(0, String.class));
				CoffeeType substitute = substituteFor(missing);
				transition(OrderStatus.AWAITING_SUBSTITUTION,
						"out of stock: " + missing + "; offered " + substitute);
				activities.notifyCustomer(orderId(),
						"We're out of " + missing + ". Accept " + substitute + " instead?");

				this.substitutionAccepted = null;
				boolean responded = Workflow.await(SUBSTITUTION_DEADLINE,
						() -> substitutionAccepted != null || cancelRequested);
				if (cancelRequested) {
					throw new CancelledSignal("cancelled while awaiting substitution");
				}
				if (!responded) {
					throw new CancelledSignal("substitution offer expired"); // F3 (timeout)
				}
				if (Boolean.FALSE.equals(substitutionAccepted)) {
					throw new CancelledSignal("substitution declined"); // F3 (declined)
				}
				this.items = swap(items, missing, substitute); // accepted -> retry with the substitute
			}
		}
	}

	private void brewWithSla(OrderRequest request) {
		transition(OrderStatus.BREWING, "barista is making the drinks");
		activities.notifyCustomer(orderId(), "We're making your drinks");

		boolean readyInTime = Workflow.await(BREW_SLA, () -> allReady() || cancelRequested);
		if (cancelRequested) {
			throw new CancelledSignal("cancelled while brewing");
		}
		if (!readyInTime) {
			this.escalated = true;
			activities.notifyCustomer(orderId(),
					"Sorry for the wait — a complimentary item has been added to your order.");
			activities.notifyCustomer("manager:" + request.storeId(),
					"Brew SLA breached for order " + orderId() + " — please expedite.");
			transition(OrderStatus.BREWING, "brew SLA breached; escalated; still waiting");
			Workflow.await(() -> allReady() || cancelRequested);
			if (cancelRequested) {
				throw new CancelledSignal("cancelled while brewing (post-escalation)");
			}
		}
	}

	// ---- terminal / compensation paths ----

	/** Customer cancel, substitution decline/timeout: undo by stage. */
	private OrderResult handleCancellation(String reason) {
		boolean refunded = false;
		if (paymentId != null) {
			payment.refundPayment(paymentId); // exactly-once-safe, idempotent
			refunded = true;
			paymentId = null;
		}
		boolean released = false;
		if (reservationId != null && !drinksMade) {
			activities.releaseInventory(reservationId); // not consumed yet -> give it back
			released = true;
		}
		transition(OrderStatus.CANCELLED, reason
				+ (refunded ? "; refunded" : "")
				+ (released ? "; inventory released" : "")
				+ (drinksMade ? "; drinks already made (wasted)" : ""));
		activities.notifyCustomer(orderId(), "Your order was cancelled.");
		return new OrderResult(OrderStatus.CANCELLED, null, note);
	}

	/** F5: drinks were made but never collected — waste policy: refund, no release. */
	private OrderResult abandon() {
		if (paymentId != null) {
			payment.refundPayment(paymentId);
			paymentId = null;
		}
		transition(OrderStatus.ABANDONED, "not collected within " + PICKUP_TIMEOUT.toMinutes()
				+ " min; refunded per waste policy (drinks discarded)");
		activities.notifyCustomer(orderId(), "Your order wasn't collected and has been refunded.");
		return new OrderResult(OrderStatus.ABANDONED, null, note);
	}

	private OrderResult handleActivityFailure(ActivityFailure failure) {
		if (asType(failure, OrderActivities.TYPE_PAYMENT_DECLINED) != null) { // F2
			if (reservationId != null) {
				activities.releaseInventory(reservationId);
			}
			activities.notifyCustomer(orderId(), "Your payment was declined; the order was cancelled.");
			transition(OrderStatus.FAILED, "payment permanently declined; inventory released; no loyalty");
			return new OrderResult(OrderStatus.FAILED, null, note);
		}
		ApplicationFailure validation = asType(failure, OrderActivities.TYPE_VALIDATION);
		if (validation != null) {
			transition(OrderStatus.FAILED, "validation failed: " + validation.getOriginalMessage());
			return new OrderResult(OrderStatus.FAILED, null, note);
		}
		throw failure; // anything unexpected: let Temporal surface it
	}

	// ---- signals ----

	@Override
	public void baristaStarted() {
		this.baristaStarted = true;
	}

	@Override
	public void drinkReady(int index) {
		if (index >= 0 && index < drinksTotal) {
			readyDrinks.add(index);
		}
	}

	@Override
	public void customerCollected() {
		this.collected = true;
	}

	@Override
	public void cancel() {
		this.cancelRequested = true;
	}

	@Override
	public void substitutionResponse(boolean accepted) {
		this.substitutionAccepted = accepted;
	}

	// ---- query ----

	@Override
	public OrderState getState() {
		return new OrderState(status, readyDrinks.size(), drinksTotal, paymentId,
				reservationId, escalated, note);
	}

	// ---- small helpers ----

	private void transition(OrderStatus next, String why) {
		this.status = next;
		this.note = why;
	}

	private void ensureNotCancelled() {
		if (cancelRequested) {
			throw new CancelledSignal("cancelled by customer");
		}
	}

	private boolean allReady() {
		return readyDrinks.size() >= drinksTotal;
	}

	private String orderId() {
		return Workflow.getInfo().getWorkflowId();
	}

	private int loyaltyPoints(BigDecimal total) {
		return total.intValue(); // 1 point per whole currency unit
	}

	/** Pull a non-retryable ApplicationFailure of the given type out of an ActivityFailure. */
	private static ApplicationFailure asType(ActivityFailure failure, String type) {
		if (failure.getCause() instanceof ApplicationFailure app && type.equals(app.getType())) {
			return app;
		}
		return null;
	}

	private static CoffeeType substituteFor(CoffeeType missing) {
		return switch (missing) {
			case COLD_BREW -> CoffeeType.AMERICANO;
			case LATTE, CAPPUCCINO, FLAT_WHITE -> CoffeeType.CORTADO;
			case MOCHA -> CoffeeType.LATTE;
			default -> CoffeeType.AMERICANO;
		};
	}

	private static List<OrderRequest.LineItem> swap(
			List<OrderRequest.LineItem> items, CoffeeType from, CoffeeType to) {
		List<OrderRequest.LineItem> out = new ArrayList<>(items.size());
		for (OrderRequest.LineItem item : items) {
			out.add(item.coffeeType() == from
					? new OrderRequest.LineItem(to, item.quantity())
					: item);
		}
		return out;
	}

	/** Internal control-flow signal for the cancel/decline/timeout off-ramps. */
	private static final class CancelledSignal extends RuntimeException {
		CancelledSignal(String reason) {
			super(reason);
		}
	}
}
