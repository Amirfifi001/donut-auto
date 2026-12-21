package com.donutauto;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns the lines of "jobs" in config/donutauto.json into tasks. Supported lines:
 *   walk <loc>
 *   buybooks <loc> <enchant> <level> <count> <maxEmeralds>   (walks to <loc> first)
 *   anvil <helmet|chestplate|leggings|boots> <count>
 *   buyxp <bottles> <pricePerBottle>       (order XP bottles in /orders, waits until delivered)
 *   shower <loc> <level>                   (walks to <loc>, runs the XP shower lever until this level)
 *   buyanvil <stacks>                      (buy the cheapest full stack of anvils on the AH, stacks times)
 *   buystack <term> <itemId> <stacks> <maxPrice>   (cheapest full 64-stack on the AH, e.g. buystack emerald_block emerald_block 1 3m)
 *   fillshulker [color]                    (places the shulker box if none stands nearby, walks to it, moves all enchanted books in)
 *   placeshulker <color> | pickshulker <color>   (put a box down / break it with a pickaxe and pick it up, contents kept)
 *   craftemerald                           (emerald blocks -> emeralds, 2x2 grid)
 *   bookshelf <count>                      (place + break bookshelves with an axe -> empty books)
 *   anvilplace                             (put anvils from the inventory on every empty saved anvil spot)
 *   sellah <count> <price>                 (hold a shulker box and run /ah sell <price>, count times)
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
					case "buyxp" -> {
						if (w.length != 3) return err(where + "usage: buyxp <bottles> <pricePerBottle>");
						int bottles = Integer.parseInt(w[1]);
						int price = Integer.parseInt(w[2]);
						if (bottles < 1 || bottles > 100000 || price < 1) return err(where + "bottles 1..100000, price at least 1");
						tasks.add(new BuyXpTask(bottles, price));
					}
					case "shower" -> {
						if (w.length != 3) return err(where + "usage: shower <loc> <level>");
						if (!Config.get().locations.containsKey(w[1])) return err(where + "unknown location " + w[1]);
						int lvl = Integer.parseInt(w[2]);
						if (lvl < 1 || lvl > 100) return err(where + "level must be 1..100");
						tasks.add(new WalkTask(w[1]));
						tasks.add(new XpShowerTask(lvl));
					}
					case "buyanvil" -> {
						if (w.length != 2) return err(where + "usage: buyanvil <stacks>");
						int n = Integer.parseInt(w[1]);
						if (n < 1 || n > 9) return err(where + "stacks must be 1..9");
						tasks.add(new BuyAnvilTask(n));
					}
					case "buystack" -> {
						if (w.length != 5) return err(where + "usage: buystack <term> <itemId> <stacks> <maxPrice like 3m>");
						int n = Integer.parseInt(w[3]);
						long cap = PriceParser.parse(w[4]);
						if (n < 1 || n > 9 || cap < 1) return err(where + "stacks 1..9 and a price like 3m");
						tasks.add(new BuyStackTask(w[1], w[2], n, cap));
					}
					case "bookshelf" -> {
						if (w.length != 2) return err(where + "usage: bookshelf <count>");
						int n = Integer.parseInt(w[1]);
						if (n < 1 || n > 256) return err(where + "count must be 1..256");
						tasks.add(new BookshelfTask(n));
					}
					case "fillshulker" -> {
						String col = w.length > 1 ? w[1].toLowerCase(Locale.ROOT) : "any";
						if (w.length > 2 || !ShulkerTask.validColor(col)) return err(where + "usage: fillshulker [yellow|pink|red|white|plain|any]");
						if (!col.equals("any")) tasks.add(new ShulkerTask(ShulkerTask.Mode.PLACE, col));
						tasks.add(new FillShulkerTask(col));
					}
					case "placeshulker", "pickshulker" -> {
						if (w.length != 2 || !ShulkerTask.validColor(w[1])) return err(where + "usage: " + w[0] + " <yellow|pink|red|white|plain|any>");
						tasks.add(new ShulkerTask(w[0].equalsIgnoreCase("placeshulker") ? ShulkerTask.Mode.PLACE : ShulkerTask.Mode.PICK, w[1]));
					}
					case "craftemerald" -> tasks.add(new CraftEmeraldTask());
					case "anvilplace" -> {
						if (w.length != 1) return err(where + "usage: anvilplace");
						tasks.add(new AnvilPlaceTask());
					}
					case "sellah" -> {
						if (w.length != 3) return err(where + "usage: sellah <count> <price, like 2m>");
						int n = Integer.parseInt(w[1]);
						if (n < 1 || n > 18) return err(where + "count must be 1..18");
						if (!SellAhTask.PRICE.matcher(w[2]).matches()) return err(where + "price like 2m, 500k or 1500000");
						tasks.add(new SellAhTask(n, w[2].toLowerCase(Locale.ROOT)));
					}
					default -> {
						return err(where + "unknown step");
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
