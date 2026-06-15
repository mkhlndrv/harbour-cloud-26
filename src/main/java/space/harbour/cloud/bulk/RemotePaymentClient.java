package space.harbour.cloud.bulk;

import space.harbour.cloud.shard.PendingPayment;

/**
 * Registers a single payment with the remote system (the existing synchronous
 * payments API). Implementations throw on failure; the worker decides what to do.
 */
public interface RemotePaymentClient {

	/** Registers the payment remotely and returns the remote payment id. */
	String register(PendingPayment payment) throws Exception;
}
