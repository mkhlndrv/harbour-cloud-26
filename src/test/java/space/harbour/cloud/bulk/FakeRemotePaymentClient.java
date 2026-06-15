package space.harbour.cloud.bulk;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import space.harbour.cloud.shard.PendingPayment;

/** Test double for the remote system: records what it was asked to register, or
 * fails every call when {@code fail} is set. */
class FakeRemotePaymentClient implements RemotePaymentClient {

	final List<String> registered = new CopyOnWriteArrayList<>();
	volatile boolean fail = false;

	@Override
	public String register(PendingPayment payment) {
		if (fail) {
			throw new IllegalStateException("remote unavailable");
		}
		registered.add(payment.id());
		return "remote-" + payment.id();
	}
}
