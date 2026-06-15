package space.harbour.cloud.bulk;

/** Status of a bulk request, returned to a polling client. */
public record RequestStatusResponse(
		String requestId,
		String status,
		int total,
		int done,
		int failed) {

	static RequestStatusResponse from(RequestStatus status) {
		return new RequestStatusResponse(
				status.requestId(), status.status(), status.total(), status.done(), status.failed());
	}
}
