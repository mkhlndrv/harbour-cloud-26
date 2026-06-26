package space.harbour.cloud.orders;

import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import space.harbour.cloud.payments.CoffeeType;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Tiny CLI to drive the workflow from a terminal — start an order, send the
 * external signals, or query the current state.
 *
 * <pre>
 *   ./gradlew orderCli --args="start LATTE:2 COLD_BREW:1"
 *   ./gradlew orderCli --args="start LATTE:2 --card decline-1"   # F2
 *   ./gradlew orderCli --args="signal &lt;wfId&gt; ready 0"
 *   ./gradlew orderCli --args="signal &lt;wfId&gt; collected"
 *   ./gradlew orderCli --args="signal &lt;wfId&gt; cancel"
 *   ./gradlew orderCli --args="signal &lt;wfId&gt; substitution accept"
 *   ./gradlew orderCli --args="status &lt;wfId&gt;"
 * </pre>
 */
public final class OrderCli {

	private OrderCli() {
	}

	public static void main(String[] args) {
		if (args.length == 0) {
			System.out.println("usage: start|signal|status ...");
			return;
		}
		String target = System.getenv().getOrDefault("TEMPORAL_TARGET", "127.0.0.1:7233");
		WorkflowServiceStubs service = WorkflowServiceStubs.newServiceStubs(
				WorkflowServiceStubsOptions.newBuilder().setTarget(target).build());
		WorkflowClient client = WorkflowClient.newInstance(service);

		switch (args[0]) {
			case "start" -> start(client, args);
			case "signal" -> signal(client, args);
			case "status" -> status(client, args);
			default -> System.out.println("unknown command: " + args[0]);
		}
		System.exit(0);
	}

	private static void start(WorkflowClient client, String[] args) {
		String store = "store-london-01";
		String currency = "GBP";
		String card = "card-saved-1";
		String loyalty = "card-123";
		List<OrderRequest.LineItem> items = new ArrayList<>();

		for (int i = 1; i < args.length; i++) {
			String a = args[i];
			switch (a) {
				case "--store" -> store = args[++i];
				case "--currency" -> currency = args[++i];
				case "--card" -> card = args[++i];
				case "--loyalty" -> loyalty = args[++i];
				default -> items.add(parseItem(a)); // e.g. LATTE:2
			}
		}
		if (items.isEmpty()) {
			items.add(new OrderRequest.LineItem(CoffeeType.LATTE, 2));
			items.add(new OrderRequest.LineItem(CoffeeType.COLD_BREW, 1));
		}

		String id = "order-" + UUID.randomUUID();
		OrderWorkflow workflow = client.newWorkflowStub(OrderWorkflow.class,
				WorkflowOptions.newBuilder()
						.setTaskQueue(OrderWorkflow.TASK_QUEUE)
						.setWorkflowId(id)
						.build());
		OrderRequest request = new OrderRequest(store, items, currency, card, loyalty);
		WorkflowExecution execution = WorkflowClient.start(workflow::placeOrder, request);

		System.out.println("started workflowId=" + execution.getWorkflowId());
		System.out.println("  items=" + items + " store=" + store + " card=" + card);
		System.out.println("signal it with:  ./gradlew orderCli --args=\"signal "
				+ execution.getWorkflowId() + " ready 0\"");
	}

	private static void signal(WorkflowClient client, String[] args) {
		String id = args[1];
		String name = args[2];
		OrderWorkflow workflow = client.newWorkflowStub(OrderWorkflow.class, id);
		switch (name) {
			case "barista-started" -> workflow.baristaStarted();
			case "ready" -> workflow.drinkReady(Integer.parseInt(args[3]));
			case "collected" -> workflow.customerCollected();
			case "cancel" -> workflow.cancel();
			case "substitution" -> workflow.substitutionResponse("accept".equalsIgnoreCase(args[3]));
			default -> {
				System.out.println("unknown signal: " + name);
				return;
			}
		}
		System.out.println("sent '" + name + "' to " + id);
	}

	private static void status(WorkflowClient client, String[] args) {
		OrderWorkflow workflow = client.newWorkflowStub(OrderWorkflow.class, args[1]);
		OrderState state = workflow.getState();
		System.out.println("status=" + state.status()
				+ " drinks=" + state.drinksReady() + "/" + state.drinksTotal()
				+ " payment=" + state.paymentId()
				+ " escalated=" + state.escalated()
				+ "\n  note: " + state.note());
	}

	private static OrderRequest.LineItem parseItem(String spec) {
		String[] parts = spec.split(":");
		CoffeeType type = CoffeeType.valueOf(parts[0].toUpperCase());
		int qty = parts.length > 1 ? Integer.parseInt(parts[1]) : 1;
		return new OrderRequest.LineItem(type, qty);
	}
}
