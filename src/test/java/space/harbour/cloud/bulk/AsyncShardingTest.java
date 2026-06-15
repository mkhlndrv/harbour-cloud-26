package space.harbour.cloud.bulk;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import space.harbour.cloud.shard.PaymentShardRepository;
import space.harbour.cloud.shard.SchemaInitializer;
import space.harbour.cloud.shard.ShardManager;
import space.harbour.cloud.shard.ShardProperties;
import space.harbour.cloud.shard.ShardRouter;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Wires the sharding stack over two embedded H2 databases (one per shard) and
 * checks that payments land on the right shard and that the worker drives a
 * request to completion.
 */
class AsyncShardingTest {

	private ShardManager shards;
	private ShardRouter router;
	private PaymentShardRepository payments;
	private ImportRequestRepository requests;
	private BulkPaymentService service;
	private FakeRemotePaymentClient remote;
	private AsyncPaymentWorker worker;

	@BeforeEach
	void setUp() {
		String prefix = "t" + UUID.randomUUID().toString().replace("-", "");
		ShardProperties props = new ShardProperties();
		props.setUrls(List.of(h2(prefix + "0"), h2(prefix + "1")));
		props.setUsername("sa");
		props.setPassword("");

		shards = new ShardManager(props);
		new SchemaInitializer(shards).init();
		router = new ShardRouter(shards);
		payments = new PaymentShardRepository(shards, router);
		requests = new ImportRequestRepository(shards);
		service = new BulkPaymentService(requests, payments);
		remote = new FakeRemotePaymentClient();
		worker = new AsyncPaymentWorker(shards, payments, requests, remote, false, 50);
	}

	@AfterEach
	void tearDown() {
		shards.close();
	}

	private static String h2(String name) {
		return "jdbc:h2:mem:" + name + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=false";
	}

	private BulkPaymentRequest bulkOf(String... cards) {
		List<BulkPaymentItem> items = java.util.Arrays.stream(cards)
				.map(card -> new BulkPaymentItem("LATTE", new BigDecimal("3.50"), "EUR", card))
				.toList();
		return new BulkPaymentRequest("store-1", items);
	}

	@Test
	void storesRequestAsPendingWithCorrectTotal() {
		String id = service.submit(bulkOf("a", "b", "c")).requestId();
		RequestStatusResponse status = service.status(id).orElseThrow();
		assertThat(status.status()).isEqualTo("PENDING");
		assertThat(status.total()).isEqualTo(3);
		assertThat(status.done()).isZero();
	}

	@Test
	void routesEachPaymentToTheShardForItsCard() {
		BulkPaymentRequest bulk = bulkOf("alice", "bob", "carol", "dave", "erin");
		String id = service.submit(bulk).requestId();

		int onShard0 = payments.countForRequest(0, id);
		int onShard1 = payments.countForRequest(1, id);
		assertThat(onShard0 + onShard1).isEqualTo(5);

		// each card must sit on exactly the shard the router selects
		long expectedShard0 = bulk.items().stream()
				.filter(item -> router.indexFor(item.loyaltyCardId()) == 0)
				.count();
		assertThat(onShard0).isEqualTo((int) expectedShard0);
	}

	@Test
	void workerRegistersEveryPaymentAndCompletesTheRequest() {
		String id = service.submit(bulkOf("alice", "bob", "carol", "dave")).requestId();

		int processed = worker.processOnce();

		assertThat(processed).isEqualTo(4);
		assertThat(remote.registered).hasSize(4);
		RequestStatusResponse status = service.status(id).orElseThrow();
		assertThat(status.status()).isEqualTo("DONE");
		assertThat(status.done()).isEqualTo(4);
		assertThat(status.failed()).isZero();
	}

	@Test
	void workerMarksFailuresButStillCompletesTheRequest() {
		remote.fail = true;
		String id = service.submit(bulkOf("alice", "bob")).requestId();

		worker.processOnce();

		RequestStatusResponse status = service.status(id).orElseThrow();
		assertThat(status.status()).isEqualTo("DONE");
		assertThat(status.failed()).isEqualTo(2);
		assertThat(status.done()).isZero();
	}

	@Test
	void claimedPaymentsAreNotProcessedTwice() {
		service.submit(bulkOf("alice", "bob"));
		assertThat(worker.processOnce()).isEqualTo(2);
		assertThat(worker.processOnce()).isZero();
	}
}
