package space.harbour.cloud.bulk;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Async bulk payments API.
 *
 * <p>{@code POST} stores the request and returns {@code 202 Accepted} with an id;
 * the client then polls {@code GET /{id}} for progress while the worker registers
 * each payment with the remote system in the background.
 */
@RestController
@RequestMapping("/api/v1/bulk-payments")
public class BulkPaymentController {

	private final BulkPaymentService service;

	public BulkPaymentController(BulkPaymentService service) {
		this.service = service;
	}

	@PostMapping
	public ResponseEntity<BulkSubmitResponse> submit(@Valid @RequestBody BulkPaymentRequest request) {
		return ResponseEntity.accepted().body(service.submit(request));
	}

	@GetMapping("/{requestId}")
	public ResponseEntity<RequestStatusResponse> status(@PathVariable String requestId) {
		return service.status(requestId)
				.map(ResponseEntity::ok)
				.orElseGet(() -> ResponseEntity.notFound().build());
	}
}
