package space.harbour.cloud.bulk;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class BulkPaymentControllerTest {

	@TestConfiguration
	static class FakeRemoteConfig {
		@Bean
		@Primary
		RemotePaymentClient fakeRemote() {
			return new FakeRemotePaymentClient();
		}
	}

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private AsyncPaymentWorker worker;

	private MockMvc mockMvc() {
		return MockMvcBuilders.webAppContextSetup(context).build();
	}

	private static final String BULK_BODY = """
			{
			  "storeId": "store-london-01",
			  "items": [
			    {"coffeeType": "LATTE", "price": 3.50, "currency": "EUR", "loyaltyCardId": "card-1"},
			    {"coffeeType": "ESPRESSO", "price": 2.00, "currency": "EUR", "loyaltyCardId": "card-2"},
			    {"coffeeType": "MOCHA", "price": 4.20, "currency": "EUR", "loyaltyCardId": "card-3"}
			  ]
			}
			""";

	@Test
	void submitReturns202WithRequestIdThenProcessesToDone() throws Exception {
		String response = mockMvc().perform(post("/api/v1/bulk-payments")
						.contentType(MediaType.APPLICATION_JSON)
						.content(BULK_BODY))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.requestId").exists())
				.andExpect(jsonPath("$.status").value("PENDING"))
				.andExpect(jsonPath("$.total").value(3))
				.andReturn().getResponse().getContentAsString();

		Matcher matcher = Pattern.compile("\"requestId\"\\s*:\\s*\"([^\"]+)\"").matcher(response);
		matcher.find();
		String requestId = matcher.group(1);

		// before processing: still pending
		mockMvc().perform(get("/api/v1/bulk-payments/{id}", requestId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.total").value(3))
				.andExpect(jsonPath("$.done").value(0));

		// run the worker, then it should be done
		worker.processOnce();

		mockMvc().perform(get("/api/v1/bulk-payments/{id}", requestId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("DONE"))
				.andExpect(jsonPath("$.done").value(3))
				.andExpect(jsonPath("$.failed").value(0));
	}

	@Test
	void unknownRequestReturns404() throws Exception {
		mockMvc().perform(get("/api/v1/bulk-payments/{id}", "does-not-exist"))
				.andExpect(status().isNotFound());
	}

	@Test
	void emptyItemsAreRejectedWith400() throws Exception {
		mockMvc().perform(post("/api/v1/bulk-payments")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"storeId\":\"s\",\"items\":[]}"))
				.andExpect(status().isBadRequest());
	}
}
