package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.text.Text;

/** Work / break cycle so a long session is not one endless block. Off by default. */
public class Schedule {
	private int workedTicks;
	private int breakTicks;
	private boolean onBreak;
	private boolean disconnectBreak;

	public boolean isOnBreak() {
		return onBreak;
	}

	public String describe() {
		Config cfg = Config.get();
		if (!cfg.scheduleEnabled) return "off";
		if (onBreak) return "on break (" + breakTicks / 1200 + "/" + cfg.breakMinutes + " min)";
		return "working (" + workedTicks / 1200 + "/" + cfg.workMinutes + " min)";
	}

	/** While offline. If the break was a disconnect, coming back means the break is over. */
	public void onDisconnected() {
		if (disconnectBreak) reset();
	}

	public void reset() {
		disconnectBreak = false;
		onBreak = false;
		workedTicks = 0;
		breakTicks = 0;
	}

	/** @param working true while the tasks are really running (not waiting for join, lag or food) */
	public void tick(MinecraftClient client, boolean working) {
		Config cfg = Config.get();
		if (!cfg.scheduleEnabled) {
			onBreak = false;
			return;
		}

		if (onBreak) {
			if (++breakTicks >= cfg.breakMinutes * 1200) {
				onBreak = false;
				workedTicks = 0;
				Alerts.notifyUser("break is over, continuing");
			}
			return;
		}
		if (!working) return;

		if (++workedTicks >= cfg.workMinutes * 1200) {
			onBreak = true;
			breakTicks = 0;
			Alerts.notifyUser("break time: " + cfg.breakMinutes + " min, mode " + cfg.breakMode);
			if ("disconnect".equalsIgnoreCase(cfg.breakMode)) {
				ClientPlayNetworkHandler handler = client.getNetworkHandler();
				if (handler != null) {
					disconnectBreak = true;
					DonutAutoClient.RECONNECT.scheduleReturn(cfg.breakMinutes * 60_000L);
					handler.getConnection().disconnect(Text.literal("DonutAuto: break"));
				}
			}
		}
	}
}
