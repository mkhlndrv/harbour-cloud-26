package space.harbour.cloud.bulk;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import space.harbour.cloud.shard.PaymentShardRepository;
import space.harbour.cloud.shard.PendingPayment;
import space.harbour.cloud.shard.ShardManager;

/**
 * Drains pending payments to the remote system. On each tick it claims a batch
 * from every shard, registers each payment remotely, and records the outcome -
 * marking the payment DONE or FAILED and folding it into its request's counters.
 * The request flips to DONE once every payment has reached a terminal state.
 *
 * <p>Because pending work lives in the database, an interrupted run simply gets
 * picked up again on the next tick (or after a restart).
 */
@Component
public class AsyncPaymentWorker {

	private static final Logger log = LoggerFactory.getLogger(AsyncPaymentWorker.class);

	private final ShardManager shards;
	private final PaymentShardRepository payments;
	private final ImportRequestRepository requests;
	private final RemotePaymentClient remote;
	private final boolean enabled;
	private final int batchSize;

	public AsyncPaymentWorker(ShardManager shards, PaymentShardRepository payments,
			ImportRequestRepository requests, RemotePaymentClient remote,
			@Value("${async.worker.enabled:true}") boolean enabled,
			@Value("${async.worker.batch-size:50}") int batchSize) {
		this.shards = shards;
		this.payments = payments;
		this.requests = requests;
		this.remote = remote;
		this.enabled = enabled;
		this.batchSize = batchSize;
	}

	@Scheduled(fixedDelayString = "${async.worker.interval-ms:1000}")
	public void tick() {
		if (enabled) {
			processOnce();
		}
	}

	/** Runs one full pass over every shard. Returns how many payments it handled. */
	public int processOnce() {
		int processed = 0;
		for (int shard = 0; shard < shards.count(); shard++) {
			for (PendingPayment payment : payments.claimPending(shard, batchSize)) {
				process(shard, payment);
				processed++;
			}
		}
		return processed;
	}

	private void process(int shard, PendingPayment payment) {
		try {
			String remoteId = remote.register(payment);
			payments.markDone(shard, payment.id(), remoteId);
			requests.recordResult(payment.requestId(), true);
		}
		catch (Exception ex) {
			log.warn("payment {} failed to register remotely: {}", payment.id(), ex.getMessage());
			payments.markFailed(shard, payment.id());
			requests.recordResult(payment.requestId(), false);
		}
	}
}
