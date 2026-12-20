package com.donutauto;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns the lines of "jobs" in config/donutauto.json into tasks. Supported lines:
 *   walk <loc>
 *   buybooks <loc> <enchant> <level> <count> <maxEmeralds>   (walks to <loc> first)
 *   anvil <helmet|chestplate|leggings|boots> <count>
 *   wait <seconds>
 * A bad line means nothing starts: the first error is returned.
 */
public final class Jobs {
	private Jobs() {}

	public record Result(List<Task> tasks, String error) {}

	public static Result parse(List<String> lines) {
		List<Task> tasks = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			String line = lines.get(i) == null ? "" : lines.get(i).strip();
			if (line.isEmpty() || line.startsWith("#")) continue;
			String[] w = line.split("\\s+");
			String where = "job " + (i + 1) + " (" + line + "): ";
			try {
				switch (w[0].toLowerCase(Locale.ROOT)) {
					case "walk" -> {
						if (w.length != 2) return err(where + "usage: walk <loc>");
						if (!Config.get().locations.containsKey(w[1])) return err(where + "unknown location " + w[1]);
						tasks.add(new WalkTask(w[1]));
					}
					case "wait" -> {
						if (w.length != 2) return err(where + "usage: wait <seconds>");
						int s = Integer.parseInt(w[1]);
						if (s < 1 || s > 7200) return err(where + "seconds must be 1..7200");
						tasks.add(new WaitTask(s));
					}
					case "anvil" -> {
						if (w.length != 3) return err(where + "usage: anvil <piece> <count>");
						String piece = w[1].toLowerCase(Locale.ROOT);
						if (!List.of("helmet", "chestplate", "leggings", "boots").contains(piece)) return err(where + "unknown piece");
						int n = Integer.parseInt(w[2]);
						if (n < 1 || n > 108) return err(where + "count must be 1..108");
						tasks.add(new AnvilTask(piece, n));
					}
					case "buybooks" -> {
						if (w.length != 6) return err(where + "usage: buybooks <loc> <enchant> <level> <count> <maxEmeralds>");
						if (!Config.get().locations.containsKey(w[1])) return err(where + "unknown location " + w[1]);
						String enchant = w[2].toLowerCase(Locale.ROOT);
						int level = Integer.parseInt(w[3]);
						int count = Integer.parseInt(w[4]);
						int price = Integer.parseInt(w[5]);
						if (AnvilPlanner.parse(enchant + ":" + level) == null) return err(where + "unknown enchantment or level");
						if (count < 1 || count > 2304 || price < 1 || price > 64) return err(where + "count 1..2304, price 1..64");
						tasks.add(new WalkTask(w[1]));
						tasks.add(new BuyBooksTask(enchant, level, count, price));
					}
					default -> {
						return err(where + "unknown step (orders, AH, shower and packing are not built yet)");
					}
				}
			} catch (NumberFormatException e) {
				return err(where + "a number is not valid");
			}
		}
		if (tasks.isEmpty()) return err("no jobs configured");
		return new Result(tasks, null);
	}

	private static Result err(String text) {
		return new Result(List.of(), text);
	}
}
