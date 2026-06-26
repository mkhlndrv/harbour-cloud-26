package space.harbour.cloud.orders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.temporal.failure.ApplicationFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import space.harbour.cloud.payments.CoffeeType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Real implementations of the order steps. These run in the worker process and
 * are free to do non-deterministic things (HTTP, clocks, UUIDs) — that is the
 * whole point of keeping them out of the workflow.
 *
 * <p>Two demo hooks make the failure scenarios easy to trigger without a real
 * bank or warehouse:
 * <ul>
 *   <li>a saved card id starting with {@code decline} makes payment fail
 *       permanently (F2);</li>
 *   <li>the {@code OUT_OF_STOCK} env var / system property (comma-separated
 *       coffee types) makes those items unavailable (F3).</li>
 * </ul>
 * F1 needs no hook — point {@code PAYMENTS_BASE_URL} at the Toxiproxy port and
 * inject a timeout toxic.
 */
public class OrderActivitiesImpl implements OrderActivities {

	private static final Logger log = LoggerFactory.getLogger(OrderActivitiesImpl.class);

	private static final Map<CoffeeType, BigDecimal> PRICES = Map.ofEntries(
			Map.entry(CoffeeType.ESPRESSO, new BigDecimal("2.20")),
			Map.entry(CoffeeType.DOUBLE_ESPRESSO, new BigDecimal("2.70")),
			Map.entry(CoffeeType.AMERICANO, new BigDecimal("2.80")),
			Map.entry(CoffeeType.LATTE, new BigDecimal("3.50")),
			Map.entry(CoffeeType.CAPPUCCINO, new BigDecimal("3.40")),
			Map.entry(CoffeeType.FLAT_WHITE, new BigDecimal("3.60")),
			Map.entry(CoffeeType.MOCHA, new BigDecimal("3.80")),
			Map.entry(CoffeeType.CORTADO, new BigDecimal("3.10")),
			Map.entry(CoffeeType.MACCHIATO, new BigDecimal("2.90")),
			Map.entry(CoffeeType.COLD_BREW, new BigDecimal("3.30")));

	private final String paymentsBaseUrl;
	private final Set<CoffeeType> outOfStock;
	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(2)).build();
	private final ObjectMapper json = new ObjectMapper();

	public OrderActivitiesImpl() {
		this(env("PAYMENTS_BASE_URL", "http://localhost:9091"), env("OUT_OF_STOCK", ""));
	}

	OrderActivitiesImpl(String paymentsBaseUrl, String outOfStockCsv) {
		this.paymentsBaseUrl = paymentsBaseUrl.replaceAll("/$", "");
		this.outOfStock = outOfStockCsv == null || outOfStockCsv.isBlank()
				? Set.of()
				: java.util.Arrays.stream(outOfStockCsv.split(","))
						.map(String::trim).filter(s -> !s.isEmpty())
						.map(CoffeeType::valueOf).collect(Collectors.toUnmodifiableSet());
	}

	@Override
	public PriceResult validateAndPrice(OrderRequest request) {
		if (request.storeId() == null || request.storeId().isBlank()
				|| request.storeId().contains("closed")) {
			throw ApplicationFailure.newNonRetryableFailure(
					"store is closed or unknown: " + request.storeId(), TYPE_VALIDATION);
		}
		if (request.items() == null || request.items().isEmpty()) {
			throw ApplicationFailure.newNonRetryableFailure("order has no items", TYPE_VALIDATION);
		}
		BigDecimal total = BigDecimal.ZERO;
		for (OrderRequest.LineItem item : request.items()) {
			BigDecimal price = PRICES.get(item.coffeeType());
			if (price == null || item.quantity() <= 0) {
				throw ApplicationFailure.newNonRetryableFailure(
						"unknown or invalid item: " + item, TYPE_VALIDATION);
			}
			total = total.add(price.multiply(BigDecimal.valueOf(item.quantity())));
		}
		total = total.setScale(2, RoundingMode.HALF_UP);
		log.info("validated order for {} -> total {} {}", request.storeId(), total, request.currency());
		return new PriceResult(total, request.currency());
	}

	@Override
	public Reservation reserveInventory(ReserveCommand command) {
		for (OrderRequest.LineItem item : command.items()) {
			if (outOfStock.contains(item.coffeeType())) {
				throw ApplicationFailure.newNonRetryableFailure(
						"out of stock at " + command.storeId() + ": " + item.coffeeType(),
						TYPE_OUT_OF_STOCK, item.coffeeType().name());
			}
		}
		String reservationId = "rsv-" + UUID.randomUUID();
		log.info("reserved inventory {} for {}", reservationId, command.storeId());
		return new Reservation(reservationId);
	}

	@Override
	public void releaseInventory(String reservationId) {
		log.info("released inventory reservation {}", reservationId);
	}

	@Override
	public ChargeResult takePayment(ChargeCommand command) {
		// F2 demo hook: a "decline*" card is a permanent, non-retryable decline.
		if (command.savedCardId() != null
				&& command.savedCardId().toLowerCase().startsWith("decline")) {
			throw ApplicationFailure.newNonRetryableFailure(
					"card permanently declined: " + command.savedCardId(), TYPE_PAYMENT_DECLINED);
		}

		String body;
		try {
			Map<String, Object> payload = new LinkedHashMap<>();
			payload.put("coffeeType", command.coffeeType().name());
			payload.put("price", command.amount());
			payload.put("currency", command.currency());
			payload.put("loyaltyCardId", command.loyaltyCardId());
			body = json.writeValueAsString(payload);
		} catch (Exception e) {
			throw ApplicationFailure.newNonRetryableFailure(
					"could not build payment request: " + e.getMessage(), TYPE_VALIDATION);
		}

		HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(paymentsBaseUrl + "/api/v1/payments"))
				.timeout(Duration.ofSeconds(3)) // injected latency above this -> timeout -> retried
				.header("Content-Type", "application/json")
				.header("Store-Id", command.storeId())
				.header("Idempotency-Key", command.idempotencyKey()) // exactly-once across retries
				.POST(HttpRequest.BodyPublishers.ofString(body))
				.build();

		HttpResponse<String> response;
		try {
			response = http.send(httpRequest, HttpResponse.BodyHandlers.ofString());
		} catch (Exception e) {
			// timeout / connection reset / IO -> transient -> let Temporal retry (F1)
			log.warn("payment call failed transiently ({}), will retry", e.toString());
			throw new RuntimeException("payment call failed: " + e.getMessage(), e);
		}

		int code = response.statusCode();
		if (code == 200 || code == 201) {
			try {
				JsonNode node = json.readTree(response.body());
				String paymentId = node.path("paymentId").asText();
				log.info("payment {} ({}) for {}", paymentId, code == 200 ? "idempotent replay" : "new",
						command.storeId());
				return new ChargeResult(paymentId, code == 200);
			} catch (Exception e) {
				throw new RuntimeException("could not parse payment response: " + e.getMessage(), e);
			}
		}
		if (code >= 500) { // server error -> transient -> retry (F1)
			throw new RuntimeException("payments API returned " + code);
		}
		// 4xx that isn't a retry: treat as a hard decline (F2-style)
		throw ApplicationFailure.newNonRetryableFailure(
				"payment rejected with HTTP " + code + ": " + response.body(), TYPE_PAYMENT_DECLINED);
	}

	@Override
	public void refundPayment(String paymentId) {
		// The hw1 Payments API has no refund endpoint; in a real system this would
		// call the PSP's refund. Recorded here as the compensating action.
		log.info("REFUND issued for payment {}", paymentId);
	}

	@Override
	public void notifyCustomer(String orderId, String message) {
		log.info("PUSH [{}] {}", orderId, message);
	}

	@Override
	public void accrueLoyalty(String loyaltyCardId, int points) {
		log.info("LOYALTY +{} points to card {}", points, loyaltyCardId);
	}

	private static String env(String key, String fallback) {
		String value = System.getenv(key);
		if (value == null || value.isBlank()) {
			value = System.getProperty(key);
		}
		return value == null || value.isBlank() ? fallback : value;
	}
}
