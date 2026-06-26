package space.harbour.cloud.orders;

/**
 * The final outcome returned when the workflow ends.
 *
 * @param finalStatus terminal state (COMPLETED, FAILED, CANCELLED, ABANDONED)
 * @param paymentId   the charge id if a payment was taken (and not refunded), else null
 * @param note        short explanation of the outcome
 */
public record OrderResult(OrderStatus finalStatus, String paymentId, String note) {
}
