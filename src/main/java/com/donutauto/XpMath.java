package com.donutauto;

/** Vanilla experience formulas. Pure logic, no Minecraft classes. */
public final class XpMath {
	/** A bottle o' enchanting gives 3 to 11 points, 7 on average. */
	public static final double AVG_BOTTLE_POINTS = 7.0;

	private XpMath() {}

	/** Total points needed to go from level 0 to this level. */
	public static int pointsToReach(int level) {
		if (level <= 0) return 0;
		if (level <= 16) return level * level + 6 * level;
		if (level <= 31) return (int) Math.round(2.5 * level * level - 40.5 * level + 360);
		return (int) Math.round(4.5 * level * level - 162.5 * level + 2220);
	}

	public static double bottlesFor(long points) {
		return points / AVG_BOTTLE_POINTS;
	}
}
