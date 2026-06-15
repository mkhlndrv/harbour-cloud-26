package space.harbour.cloud.bulk;

import java.util.Optional;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import space.harbour.cloud.shard.ShardManager;

/**
 * Stores the per-request progress on the meta shard. {@link #recordResult} folds
 * one finished payment into the counters and flips the request to DONE once every
 * payment has reached a terminal state - all in a single atomic statement so it
 * is correct even if results arrive concurrently.
 */
@Repository
public class ImportRequestRepository {

	private static final RowMapper<RequestStatus> MAPPER = (rs, n) -> new RequestStatus(
			rs.getString("id"),
			rs.getString("store_id"),
			rs.getString("status"),
			rs.getInt("total"),
			rs.getInt("done"),
			rs.getInt("failed"));

	private final JdbcTemplate meta;

	public ImportRequestRepository(ShardManager shardManager) {
		this.meta = new JdbcTemplate(shardManager.meta());
	}

	public void create(String requestId, String storeId, int total) {
		meta.update(
				"INSERT INTO import_request(id, store_id, status, total, done, failed) "
						+ "VALUES (?,?,'PENDING',?,0,0)",
				requestId, storeId, total);
	}

	public Optional<RequestStatus> find(String requestId) {
		try {
			return Optional.ofNullable(meta.queryForObject(
					"SELECT id, store_id, status, total, done, failed "
							+ "FROM import_request WHERE id = ?",
					MAPPER, requestId));
		}
		catch (EmptyResultDataAccessException ex) {
			return Optional.empty();
		}
	}

	public void recordResult(String requestId, boolean success) {
		meta.update(
				"UPDATE import_request SET "
						+ "done = done + (CASE WHEN ? THEN 1 ELSE 0 END), "
						+ "failed = failed + (CASE WHEN ? THEN 0 ELSE 1 END), "
						+ "status = CASE WHEN (done + failed + 1) >= total THEN 'DONE' ELSE 'PROCESSING' END "
						+ "WHERE id = ?",
				success, success, requestId);
	}
}
