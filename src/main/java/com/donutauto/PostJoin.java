package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;

/**
 * After every join: settle for a few seconds, then make sure we are at home.
 * If not, send the home command and check the real position (dimension + distance).
 * Tasks only run once this is READY. Never assume a teleport worked.
 */
public class PostJoin {
	private enum S { OFFLINE, SETTLE, SEND, VERIFY, READY, FAILED }

	private S s = S.OFFLINE;
	private int wait;
	private int attempts;

	public boolean isReady() {
		return s == S.READY;
	}

	public String describe() {
		return s.name();
	}

	public void reset() {
		s = S.OFFLINE;
	}

	/** Call every tick while in a world. */
	public void tick(MinecraftClient client) {
		Config cfg = Config.get();
		switch (s) {
			case OFFLINE -> {
				s = S.SETTLE;
				wait = cfg.settleSecondsAfterJoin * 20;
				attempts = 0;
				Alerts.info("joined the server, settling");
			}
			case SETTLE -> {
				if (--wait > 0) return;
				if (!cfg.runHomeAfterJoin || !cfg.homeSet) {
					s = S.READY;
					return;
				}
				if (atHome(client)) {
					Alerts.info("already at home");
					s = S.READY;
					return;
				}
				s = S.SEND;
			}
			case SEND -> {
				attempts++;
				if (attempts > cfg.homeMaxAttempts || client.getNetworkHandler() == null) {
					s = S.FAILED;
					Alerts.notifyUser("could not get home after " + cfg.homeMaxAttempts + " tries");
					DonutAutoClient.TASKS.stop(client, "not at home");
					return;
				}
				client.getNetworkHandler().sendChatCommand(cfg.homeCommand.startsWith("/") ? cfg.homeCommand.substring(1) : cfg.homeCommand);
				wait = cfg.homeTeleportWaitSeconds * 20;
				s = S.VERIFY;
				Alerts.info("sent /" + cfg.homeCommand + " (attempt " + attempts + ")");
			}
			case VERIFY -> {
				if (atHome(client)) {
					Alerts.info("arrived home");
					s = S.READY;
				} else if (--wait <= 0) {
					s = S.SEND;
				}
			}
			case READY, FAILED -> {
			}
		}
	}

	private boolean atHome(MinecraftClient client) {
		Config cfg = Config.get();
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null) return false;
		String dimension = client.world.getRegistryKey().getValue().toString();
		if (!dimension.equals(cfg.homeDimension)) return false;
		double dx = p.getX() - cfg.homeX;
		double dy = p.getY() - cfg.homeY;
		double dz = p.getZ() - cfg.homeZ;
		return Math.sqrt(dx * dx + dy * dy + dz * dz) <= cfg.homeRadius;
	}
}
