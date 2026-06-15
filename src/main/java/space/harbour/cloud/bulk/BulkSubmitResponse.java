package space.harbour.cloud.bulk;

/** Returned immediately from a bulk submission so the client can poll by id. */
public record BulkSubmitResponse(String requestId, String status, int total) {
}
