package space.harbour.cloud.bulk;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import space.harbour.cloud.shard.PendingPayment;

/**
 * Posts a payment to the remote payments API ({@code POST /api/v1/payments}). The
 * payment's idempotency key travels as the Idempotency-Key header, so a retry
 * after a crash replays the original instead of creating a duplicate. The payload
 * is tiny and fixed, so it is built and parsed without a JSON library.
 */
@Component
public class HttpRemotePaymentClient implements RemotePaymentClient {

	private static final Pattern PAYMENT_ID = Pattern.compile("\"paymentId\"\\s*:\\s*\"([^\"]+)\"");

	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(5))
			.build();
	private final String endpoint;

	public HttpRemotePaymentClient(@Value("${remote.base-url:http://localhost:8080}") String baseUrl) {
		this.endpoint = baseUrl.replaceAll("/+$", "") + "/api/v1/payments";
	}

	@Override
	public String register(PendingPayment payment) throws Exception {
		String body = "{"
				+ "\"coffeeType\":\"" + escape(payment.coffeeType()) + "\","
				+ "\"price\":" + payment.price().toPlainString() + ","
				+ "\"currency\":\"" + escape(payment.currency()) + "\","
				+ "\"loyaltyCardId\":\"" + escape(payment.loyaltyCardId()) + "\"}";

		HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
				.timeout(Duration.ofSeconds(10))
				.header("Content-Type", "application/json")
				.header("Store-Id", payment.storeId())
				.header("Idempotency-Key", payment.idempotencyKey())
				.POST(HttpRequest.BodyPublishers.ofString(body))
				.build();

		HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
		int status = response.statusCode();
		if (status != 200 && status != 201) {
			throw new IllegalStateException("remote returned " + status + ": " + response.body());
		}
		Matcher matcher = PAYMENT_ID.matcher(response.body());
		return matcher.find() ? matcher.group(1) : null;
	}

	private static String escape(String value) {
		return value.replace("\\", "\\\\").replace("\"", "\\\"");
	}
}
