package space.harbour.cloud.bulk;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import space.harbour.cloud.shard.NewPayment;
import space.harbour.cloud.shard.PaymentShardRepository;

/**
 * Accepts a bulk request: records it on the meta shard, then writes each payment
 * to its shard as PENDING. It returns as soon as everything is stored - the
 * actual registration with the remote system happens later in the worker.
 */
@Service
public class BulkPaymentService {

	private final ImportRequestRepository requests;
	private final PaymentShardRepository payments;

	public BulkPaymentService(ImportRequestRepository requests, PaymentShardRepository payments) {
		this.requests = requests;
		this.payments = payments;
	}

	public BulkSubmitResponse submit(BulkPaymentRequest request) {
		String requestId = UUID.randomUUID().toString();
		requests.create(requestId, request.storeId(), request.items().size());

		for (BulkPaymentItem item : request.items()) {
			payments.insert(new NewPayment(
					UUID.randomUUID().toString(),
					requestId,
					request.storeId(),
					item.coffeeType(),
					item.price(),
					item.currency(),
					item.loyaltyCardId(),
					item.loyaltyCardId(),            // shard key: payments per card colocate
					UUID.randomUUID().toString()));  // stable idempotency key for the remote call
		}

		return new BulkSubmitResponse(requestId, "PENDING", request.items().size());
	}

	public Optional<RequestStatusResponse> status(String requestId) {
		return requests.find(requestId).map(RequestStatusResponse::from);
	}
}
