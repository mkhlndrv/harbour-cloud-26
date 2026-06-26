package space.harbour.cloud.orders;

/**
 * The lifecycle of one order-ahead order. The workflow is the single source of
 * truth for which state an order is in.
 *
 * <p>Happy path:
 * {@code PLACED -> VALIDATED -> INVENTORY_RESERVED -> PAID -> BREWING -> READY
 * -> COLLECTED -> COMPLETED}.
 *
 * <p>Off-ramps: {@link #FAILED} (validation or payment declined),
 * {@link #CANCELLED} (customer cancelled), {@link #ABANDONED} (never collected).
 * {@link #AWAITING_SUBSTITUTION} is a transient state while we wait for the
 * customer to accept or decline a substitution after an out-of-stock item.
 */
public enum OrderStatus {
	PLACED,
	VALIDATED,
	INVENTORY_RESERVED,
	AWAITING_SUBSTITUTION,
	PAID,
	BREWING,
	READY,
	COLLECTED,
	COMPLETED,
	FAILED,
	CANCELLED,
	ABANDONED
}
