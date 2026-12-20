package com.donutauto;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;

public final class MarketPrices {
	public enum Kind {
		PRICE("price"), TOTAL("total price"), PER_ITEM("price per item");

		private final String label;

		Kind(String label) {
			this.label = label;
		}
	}

	public record Observation(Kind kind, long amount) {
		public String describe() {
			return kind.label + ": " + (amount < 0 ? "unrecognized or conflicting" : Long.toString(amount));
		}
	}

	private MarketPrices() {}

	public static List<Observation> read(List<String> lore) {
		var amounts = new EnumMap<Kind, Long>(Kind.class);
		for (String line : lore) {
			int separator = line.indexOf(':');
			if (separator < 0) continue;
			String label = line.substring(0, separator).strip().toLowerCase(Locale.ROOT);
			Kind kind = switch (label) {
				case "price" -> Kind.PRICE;
				case "total price" -> Kind.TOTAL;
				case "unit price", "price per item" -> Kind.PER_ITEM;
				default -> null;
			};
			if (kind == null) continue;
			long amount = PriceParser.parse(line.substring(separator + 1));
			amounts.merge(kind, amount, (previous, next) -> previous.equals(next) ? previous : -1L);
		}
		return amounts.entrySet().stream()
			.map(entry -> new Observation(entry.getKey(), entry.getValue()))
			.toList();
	}
}
