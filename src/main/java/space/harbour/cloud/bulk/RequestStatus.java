package space.harbour.cloud.bulk;

/** Current progress of a bulk request, read from the meta shard. */
public record RequestStatus(
		String requestId,
		String storeId,
		String status,
		int total,
		int done,
		int failed) {
}
