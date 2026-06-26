package space.harbour.cloud.orders;

import io.temporal.activity.ActivityInterface;
import space.harbour.cloud.payments.CoffeeType;

import java.math.BigDecimal;
import java.util.List;

/**
 * The side-effecting steps of the order. Everything that talks to the outside
 * world (HTTP to the Payments API, inventory, notifications, loyalty) lives
 * here, never in the workflow — that is what keeps the workflow deterministic
 * and replayable.
 *
 * <p>Business failures are thrown as <b>non-retryable</b>
 * {@link io.temporal.failure.ApplicationFailure}s tagged with one of the
 * {@code TYPE_*} strings below, so the workflow can catch them and compensate
 * instead of Temporal retrying forever. Transient failures (timeouts, 5xx) are
 * thrown as ordinary exceptions and are retried with backoff by the SDK.
 */
@ActivityInterface
public interface OrderActivities {

	String TYPE_VALIDATION = "ValidationFailed";
	String TYPE_OUT_OF_STOCK = "OutOfStock";
	String TYPE_PAYMENT_DECLINED = "PaymentDeclined";

	/** Check the store is open and every coffee type is known; return the total. */
	PriceResult validateAndPrice(OrderRequest request);

	/** Reserve beans/milk/cups. Throws non-retryable {@code OutOfStock} if it can't. */
	Reservation reserveInventory(ReserveCommand command);

	/** Compensation for {@link #reserveInventory}. Idempotent. */
	void releaseInventory(String reservationId);

	/**
	 * Take payment via the hw1 Payments API. The idempotency key makes retries
	 * safe (exactly one charge). Throws non-retryable {@code PaymentDeclined}
	 * for a declined card; throws a plain exception (retryable) on timeout/5xx.
	 */
	ChargeResult takePayment(ChargeCommand command);

	/** Compensation for {@link #takePayment}. Idempotent. */
	void refundPayment(String paymentId);

	/** Send a push notification to the customer. */
	void notifyCustomer(String orderId, String message);

	/** Accrue loyalty points (hw1 loyalty) once the order is collected. */
	void accrueLoyalty(String loyaltyCardId, int points);

	// ---- activity DTOs (kept together; all JSON-serializable) ----

	record PriceResult(BigDecimal total, String currency) {
	}

	record ReserveCommand(String storeId, List<OrderRequest.LineItem> items) {
	}

	record Reservation(String reservationId) {
	}

	record ChargeCommand(
			String storeId,
			String idempotencyKey,
			CoffeeType coffeeType,
			BigDecimal amount,
			String currency,
			String loyaltyCardId,
			String savedCardId) {
	}

	record ChargeResult(String paymentId, boolean alreadyCharged) {
	}
}
