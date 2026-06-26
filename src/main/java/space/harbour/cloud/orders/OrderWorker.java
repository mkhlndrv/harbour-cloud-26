package space.harbour.cloud.orders;

import io.temporal.client.WorkflowClient;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;

/**
 * Runs the Temporal worker that hosts the order-ahead workflow and its
 * activities. Point it at a Temporal server with the {@code TEMPORAL_TARGET}
 * env var (default {@code 127.0.0.1:7233}).
 *
 * <p>Start with: {@code ./gradlew orderWorker}
 */
public final class OrderWorker {

	private OrderWorker() {
	}

	public static void main(String[] args) {
		String target = System.getenv().getOrDefault("TEMPORAL_TARGET", "127.0.0.1:7233");

		WorkflowServiceStubs service = WorkflowServiceStubs.newServiceStubs(
				WorkflowServiceStubsOptions.newBuilder().setTarget(target).build());
		WorkflowClient client = WorkflowClient.newInstance(service);

		WorkerFactory factory = WorkerFactory.newInstance(client);
		Worker worker = factory.newWorker(OrderWorkflow.TASK_QUEUE);
		worker.registerWorkflowImplementationTypes(OrderWorkflowImpl.class);
		worker.registerActivitiesImplementations(new OrderActivitiesImpl());

		factory.start();
		System.out.printf("Order-ahead worker started on task queue '%s' (Temporal at %s).%n",
				OrderWorkflow.TASK_QUEUE, target);
	}
}
