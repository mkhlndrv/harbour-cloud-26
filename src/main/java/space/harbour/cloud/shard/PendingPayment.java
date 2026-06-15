package space.harbour.cloud.shard;

import java.math.BigDecimal;

/** A payment claimed from a shard for processing against the remote system. */
public record PendingPayment(
		String id,
		String requestId,
		String storeId,
		String coffeeType,
		BigDecimal price,
		String currency,
		String loyaltyCardId,
		String idempotencyKey) {
}
