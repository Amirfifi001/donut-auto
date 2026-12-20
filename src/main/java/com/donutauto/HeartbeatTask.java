package com.donutauto;

import net.minecraft.client.MinecraftClient;

/** Does nothing. Lets us test the safety layer (reconnect, leave, home check) without any real work. */
public class HeartbeatTask implements Task {
	private int ticks;

	@Override
	public String name() {
		return "heartbeat";
	}

	@Override
	public boolean tick(MinecraftClient client) {
		DonutAutoClient.TASKS.markProgress();
		if (++ticks % 1200 == 0) {
			Alerts.info("heartbeat: still running (" + (ticks / 20) + " s)");
		}
		return false;
	}
}
