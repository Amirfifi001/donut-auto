package com.donutauto;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PriceParser {
	private static final Pattern NUMBER = Pattern.compile(
		"\\$?\\s*(\\d{1,3}(?:,\\d{3})+|\\d+)(\\.\\d+)?\\s*([kKmMbB])?");

	private PriceParser() {}

	public static long parse(String text) {
		if (text == null) return -1;
		Matcher amount = NUMBER.matcher(text.strip());
		if (!amount.matches()) return -1;
		String decimal = amount.group(2) == null ? "" : amount.group(2);
		String suffix = amount.group(3) == null ? "" : amount.group(3).toLowerCase(Locale.ROOT);
		int scale = switch (suffix) {
			case "k" -> 3;
			case "m" -> 6;
			case "b" -> 9;
			default -> 0;
		};
		try {
			return new BigDecimal(amount.group(1).replace(",", "") + decimal)
				.scaleByPowerOfTen(scale).longValueExact();
		} catch (ArithmeticException e) {
			return -1;
		}
	}

	public static long parseAfter(String text, String label) {
		if (text == null || label == null || label.isBlank()) return -1;
		int separator = text.indexOf(':');
		if (separator < 0 || !text.substring(0, separator).strip().equalsIgnoreCase(label.strip())) return -1;
		return parse(text.substring(separator + 1));
	}

	public static String format(long value) {
		if (value >= 1_000_000_000L) return trim(value / 1_000_000_000.0) + "B";
		if (value >= 1_000_000L) return trim(value / 1_000_000.0) + "M";
		if (value >= 1_000L) return trim(value / 1_000.0) + "K";
		return Long.toString(value);
	}

	private static String trim(double v) {
		String s = String.format(Locale.ROOT, "%.2f", v);
		if (s.contains(".")) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
		return s;
	}
}
