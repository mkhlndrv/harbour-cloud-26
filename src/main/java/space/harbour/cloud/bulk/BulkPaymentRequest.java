package space.harbour.cloud.bulk;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

/** Body of a bulk submission: a store and the payments to register for it. */
public record BulkPaymentRequest(

		@NotBlank(message = "storeId is required")
		String storeId,

		@NotEmpty(message = "items must not be empty")
		@Valid
		List<BulkPaymentItem> items) {
}
