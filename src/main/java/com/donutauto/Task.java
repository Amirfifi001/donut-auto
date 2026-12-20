package com.donutauto;

import net.minecraft.client.MinecraftClient;

/**
 * One unit of work (buy XP from orders, collect books, anvil step, pack shulkers, sell on AH ...).
 * Rules for every task: each step has a timer and a retry limit, check the state before every action,
 * and call DonutAutoClient.TASKS.markProgress() whenever a step really moved forward.
 * If something unexpected happens: stop, say why in the log, never guess.
 */
public interface Task {
	String name();

	/** Called every tick while this task is active. Return true when the task is finished. */
	boolean tick(MinecraftClient client);

	/** True when this task opens menus itself: the main loop then keeps it running while a screen is open. */
	default boolean ownsScreens() {
		return false;
	}

	default void onPause(MinecraftClient client) {}

	/** Called when the task is cancelled. Release keys, close screens, etc. */
	default void onStop(MinecraftClient client) {}
}
