package space.harbour.cloud.bulk;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** One payment inside a bulk request. The remote system does the full validation. */
public record BulkPaymentItem(

		@NotBlank(message = "coffeeType is required")
		String coffeeType,

		@NotNull(message = "price is required")
		@DecimalMin(value = "0.0", inclusive = false, message = "price must be greater than zero")
		BigDecimal price,

		@NotBlank(message = "currency is required")
		String currency,

		@NotBlank(message = "loyaltyCardId is required")
		String loyaltyCardId) {
}
