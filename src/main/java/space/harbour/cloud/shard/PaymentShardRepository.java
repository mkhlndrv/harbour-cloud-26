package space.harbour.cloud.shard;

import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes the sharded payment table. Inserts go to the shard chosen by
 * {@link ShardRouter}; processing scans each shard in turn. Claiming a payment
 * flips it PENDING -> PROCESSING with a conditional update, so the same row is
 * never handed out twice.
 */
@Repository
public class PaymentShardRepository {

	private static final RowMapper<PendingPayment> PENDING = (rs, n) -> new PendingPayment(
			rs.getString("id"),
			rs.getString("request_id"),
			rs.getString("store_id"),
			rs.getString("coffee_type"),
			rs.getBigDecimal("price"),
			rs.getString("currency"),
			rs.getString("loyalty_card_id"),
			rs.getString("idempotency_key"));

	private final List<JdbcTemplate> shards;
	private final ShardRouter router;

	public PaymentShardRepository(ShardManager shardManager, ShardRouter router) {
		this.shards = new ArrayList<>();
		for (int i = 0; i < shardManager.count(); i++) {
			this.shards.add(new JdbcTemplate(shardManager.dataSource(i)));
		}
		this.router = router;
	}

	/** Inserts a payment into the shard its key routes to, and returns that index. */
	public int insert(NewPayment payment) {
		int index = router.indexFor(payment.shardKey());
		shards.get(index).update(
				"INSERT INTO payment(id, request_id, store_id, coffee_type, price, currency, "
						+ "loyalty_card_id, shard_key, status, idempotency_key) "
						+ "VALUES (?,?,?,?,?,?,?,?,'PENDING',?)",
				payment.id(), payment.requestId(), payment.storeId(), payment.coffeeType(),
				payment.price(), payment.currency(), payment.loyaltyCardId(), payment.shardKey(),
				payment.idempotencyKey());
		return index;
	}

	/** Claims up to {@code limit} pending payments from one shard for processing. */
	public List<PendingPayment> claimPending(int shardIndex, int limit) {
		JdbcTemplate jdbc = shards.get(shardIndex);
		List<PendingPayment> candidates = jdbc.query(
				"SELECT id, request_id, store_id, coffee_type, price, currency, loyalty_card_id, "
						+ "idempotency_key FROM payment WHERE status = 'PENDING' ORDER BY id LIMIT ?",
				PENDING, limit);

		List<PendingPayment> claimed = new ArrayList<>();
		for (PendingPayment payment : candidates) {
			int updated = jdbc.update(
					"UPDATE payment SET status = 'PROCESSING' WHERE id = ? AND status = 'PENDING'",
					payment.id());
			if (updated == 1) {
				claimed.add(payment);
			}
		}
		return claimed;
	}

	public void markDone(int shardIndex, String paymentId, String remotePaymentId) {
		shards.get(shardIndex).update(
				"UPDATE payment SET status = 'DONE', remote_payment_id = ? WHERE id = ?",
				remotePaymentId, paymentId);
	}

	public void markFailed(int shardIndex, String paymentId) {
		shards.get(shardIndex).update(
				"UPDATE payment SET status = 'FAILED' WHERE id = ?", paymentId);
	}

	/** Number of rows for a request on a given shard - used by tests. */
	public int countForRequest(int shardIndex, String requestId) {
		Integer count = shards.get(shardIndex).queryForObject(
				"SELECT COUNT(*) FROM payment WHERE request_id = ?", Integer.class, requestId);
		return count == null ? 0 : count;
	}
}
