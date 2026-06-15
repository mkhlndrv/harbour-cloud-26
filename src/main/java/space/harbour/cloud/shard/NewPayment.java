package space.harbour.cloud.shard;

import java.math.BigDecimal;

/** A payment to be inserted into a shard, as part of a bulk request. */
public record NewPayment(
		String id,
		String requestId,
		String storeId,
		String coffeeType,
		BigDecimal price,
		String currency,
		String loyaltyCardId,
		String shardKey,
		String idempotencyKey) {
}
