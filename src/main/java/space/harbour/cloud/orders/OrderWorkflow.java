package space.harbour.cloud.orders;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

import java.time.Duration;

/**
 * The order-ahead orchestration. One running instance per order; it stays alive
 * from "placed" until "collected" (or one of the off-ramps), reacting to
 * external signals and timers along the way.
 */
@WorkflowInterface
public interface OrderWorkflow {

	String TASK_QUEUE = "order-ahead";

	// Timers. Real-world durations; the time-skipping test environment
	// fast-forwards them, so tests stay instant.
	Duration SUBSTITUTION_DEADLINE = Duration.ofMinutes(2);
	Duration BREW_SLA = Duration.ofMinutes(10);
	Duration PICKUP_TIMEOUT = Duration.ofMinutes(30);

	/** Runs the whole order to a terminal state. */
	@WorkflowMethod
	OrderResult placeOrder(OrderRequest request);

	/** Barista picked up the ticket and started making the drinks. */
	@SignalMethod
	void baristaStarted();

	/** Barista marked the drink at {@code index} (0-based) ready. */
	@SignalMethod
	void drinkReady(int index);

	/** Customer physically collected the order. */
	@SignalMethod
	void customerCollected();

	/** Customer cancelled — may arrive at any point. */
	@SignalMethod
	void cancel();

	/** Customer accepted (true) or declined (false) a substitution offer. */
	@SignalMethod
	void substitutionResponse(boolean accepted);

	/** Where is this order right now? */
	@QueryMethod
	OrderState getState();
}
