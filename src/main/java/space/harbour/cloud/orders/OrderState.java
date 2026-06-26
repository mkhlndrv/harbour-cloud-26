package space.harbour.cloud.orders;

/**
 * A snapshot of the order, returned by the {@code getState} query so anyone can
 * ask the workflow "where is this order right now?" without it being the source
 * of truth leaking into a database.
 *
 * @param status       current lifecycle state
 * @param drinksReady  how many drinks the barista has marked ready
 * @param drinksTotal  how many drinks were ordered
 * @param paymentId    id of the charge once payment succeeds, else {@code null}
 * @param reservationId inventory reservation id once reserved, else {@code null}
 * @param escalated    true once the brew-SLA timer fired and the order escalated
 * @param note         short human-readable note about the latest transition
 */
public record OrderState(
		OrderStatus status,
		int drinksReady,
		int drinksTotal,
		String paymentId,
		String reservationId,
		boolean escalated,
		String note) {
}
