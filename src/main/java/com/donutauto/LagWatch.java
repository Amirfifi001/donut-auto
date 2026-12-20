package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;

/** Pauses the tasks while the connection is bad: actions wait for server answers, so they must not run blind. */
public class LagWatch {
	private int high;
	private int low;
	private boolean lagging;
	private int ping;

	public boolean isLagging() {
		return lagging;
	}

	public int ping() {
		return ping;
	}

	public void reset() {
		high = 0;
		low = 0;
		lagging = false;
	}

	public static int pingOf(MinecraftClient client) {
		if (client.getNetworkHandler() == null || client.player == null) return 0;
		PlayerListEntry entry = client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
		return entry == null ? 0 : entry.getLatency();
	}

	public void tick(MinecraftClient client) {
		Config cfg = Config.get();
		ping = pingOf(client);
		if (ping > cfg.maxPingMs) {
			high++;
			low = 0;
		} else {
			low++;
			high = 0;
		}
		if (!lagging && high >= cfg.lagSeconds * 20) {
			lagging = true;
			Alerts.notifyUser("lag: ping " + ping + " ms, tasks paused");
		} else if (lagging && low >= 100) {
			lagging = false;
			Alerts.info("lag is over, tasks continue");
		}
	}
}
