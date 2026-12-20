package com.donutauto;

import net.minecraft.client.MinecraftClient;

/** Stands still for a number of seconds (e.g. waiting for villager trades to reset). Counts only while ready. */
public class WaitTask implements Task {
	private final int seconds;
	private int ticks;

	public WaitTask(int seconds) {
		this.seconds = seconds;
	}

	@Override
	public String name() {
		return "wait " + seconds + " s";
	}

	@Override
	public boolean tick(MinecraftClient client) {
		DonutAutoClient.TASKS.markProgress();
		return ++ticks >= seconds * 20;
	}
}
