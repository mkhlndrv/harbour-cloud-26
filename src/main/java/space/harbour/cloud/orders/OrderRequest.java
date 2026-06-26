package space.harbour.cloud.orders;

import space.harbour.cloud.payments.CoffeeType;

import java.util.List;

/**
 * The input to an order-ahead order: what the customer asked for and how they
 * pay. This is the workflow's start argument, so it must be JSON-serializable
 * (records are).
 *
 * @param storeId       store the order is placed at, e.g. {@code store-london-01}
 * @param items         the drinks and quantities
 * @param currency      ISO-4217 currency, e.g. {@code GBP}
 * @param savedCardId   the saved card used for payment. A value starting with
 *                      {@code decline} makes the payment activity simulate a
 *                      permanently declined card (used to demo F2).
 * @param loyaltyCardId loyalty card to accrue points to
 */
public record OrderRequest(
		String storeId,
		List<LineItem> items,
		String currency,
		String savedCardId,
		String loyaltyCardId) {

	/** One line of an order: a drink and how many of it. */
	public record LineItem(CoffeeType coffeeType, int quantity) {
	}

	/** Total number of individual drinks across all line items. */
	public int totalDrinks() {
		return items.stream().mapToInt(LineItem::quantity).sum();
	}
}
