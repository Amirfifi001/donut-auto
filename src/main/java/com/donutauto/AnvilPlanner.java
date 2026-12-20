package com.donutauto;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Anvil cost model for putting enchanted books on one item, in vanilla Java rules.
 * Pure logic, no Minecraft classes.
 *
 * Rules used (verify against the real anvil in game):
 *  - a step costs: (level x book multiplier) + penalty(item uses) + penalty(book uses)
 *  - penalty(n) = 2^n - 1, and the result has max(n_item, n_book) + 1 uses
 *  - a step that costs 40 or more levels is "Too Expensive" in survival
 *  - the XP needed for a step is at least the points between level 0 and that cost
 * Books from villagers have 0 previous uses.
 */
public final class AnvilPlanner {
	public static final int TOO_EXPENSIVE = 40;

	private record BookRule(int multiplier, int maxLevel) {}

	private static final Map<String, BookRule> BOOK_RULES = Map.ofEntries(
		Map.entry("protection", new BookRule(1, 4)),
		Map.entry("fire_protection", new BookRule(1, 4)),
		Map.entry("feather_falling", new BookRule(1, 4)),
		Map.entry("projectile_protection", new BookRule(1, 4)),
		Map.entry("blast_protection", new BookRule(2, 4)),
		Map.entry("thorns", new BookRule(4, 3)),
		Map.entry("respiration", new BookRule(2, 3)),
		Map.entry("depth_strider", new BookRule(2, 3)),
		Map.entry("aqua_affinity", new BookRule(2, 1)),
		Map.entry("unbreaking", new BookRule(1, 3)),
		Map.entry("mending", new BookRule(2, 1)),
		Map.entry("soul_speed", new BookRule(4, 3)),
		Map.entry("swift_sneak", new BookRule(4, 3))
	);
	private static final Set<String> PROTECTIONS = Set.of(
		"protection", "fire_protection", "projectile_protection", "blast_protection");

	public record Enchant(String id, int level) {
		@Override
		public String toString() {
			return id + " " + level;
		}
	}

	public record Plan(List<Enchant> order, List<Integer> stepCosts, int totalLevels,
					   int maxStep, int xpPoints, boolean possible) {}

	private AnvilPlanner() {}

	/** "protection:4" -> Enchant. Returns null if the text is not valid. */
	public static Enchant parse(String spec) {
		if (spec == null) return null;
		String[] parts = spec.strip().toLowerCase(Locale.ROOT).split(":", -1);
		if (parts.length != 2) return null;
		try {
			int level = Integer.parseInt(parts[1].trim());
			String id = parts[0].trim();
			Enchant enchant = new Enchant(id, level);
			return valid(enchant) ? enchant : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}

	public static int bookCost(Enchant e) {
		if (!valid(e)) throw new IllegalArgumentException("invalid book enchantment");
		return e.level() * BOOK_RULES.get(e.id()).multiplier();
	}

	public static boolean canApplyTo(String piece, Enchant enchant) {
		if (!valid(enchant)) return false;
		return switch (enchant.id()) {
			case "respiration", "aqua_affinity" -> piece.equals("helmet");
			case "feather_falling", "depth_strider", "soul_speed" -> piece.equals("boots");
			case "swift_sneak" -> piece.equals("leggings");
			default -> true;
		};
	}

	private static boolean valid(Enchant enchant) {
		if (enchant == null || enchant.id() == null) return false;
		BookRule rule = BOOK_RULES.get(enchant.id());
		return rule != null && enchant.level() >= 1 && enchant.level() <= rule.maxLevel();
	}

	private static void validate(List<Enchant> order) {
		Set<String> seen = new HashSet<>();
		boolean protection = false;
		for (Enchant enchant : order) {
			if (!valid(enchant)) throw new IllegalArgumentException("invalid book enchantment");
			String id = enchant.id();
			if (!seen.add(id)) throw new IllegalArgumentException("duplicate enchantment: " + id);
			if (PROTECTIONS.contains(id)) {
				if (protection) throw new IllegalArgumentException("conflicting protection enchantments");
				protection = true;
			}
		}
	}

	private static int penalty(int uses) {
		return (1 << uses) - 1;
	}

	/** Cost of applying the books to a fresh item in exactly this order. */
	public static Plan evaluate(List<Enchant> order) {
		validate(order);
		List<Integer> steps = new ArrayList<>();
		int uses = 0;
		int total = 0;
		int max = 0;
		int points = 0;
		boolean possible = true;
		for (Enchant e : order) {
			int cost = bookCost(e) + penalty(uses);
			steps.add(cost);
			total += cost;
			max = Math.max(max, cost);
			points += XpMath.pointsToReach(cost);
			if (cost >= TOO_EXPENSIVE) possible = false;
			uses++;
		}
		return new Plan(List.copyOf(order), List.copyOf(steps), total, max, points, possible);
	}

	public static Plan best(List<Enchant> enchants) {
		validate(enchants);
		List<Enchant> ordered = enchants.stream()
			.sorted(Comparator.comparingInt(AnvilPlanner::bookCost).reversed())
			.toList();
		return evaluate(ordered);
	}
}
