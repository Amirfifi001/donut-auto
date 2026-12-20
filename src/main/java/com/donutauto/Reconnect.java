package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;

import java.util.Objects;

/**
 * Reconnects after a kick, a server update/restart or a dropped connection, with growing waits.
 * It only reacts to the "Disconnected" screen, so leaving by hand through the menu is respected.
 */
public class Reconnect {
	private String lastAddress;
	private long nextAttemptAt;
	private long pendingDelayMs;
	private int attempt;
	private int dangerLeaves;
	private int stableTicks;
	private boolean gaveUp;
	private boolean reconnecting;

	public String describe() {
		return "server=" + lastAddress + ", attempts=" + attempt + ", dangerLeaves=" + dangerLeaves;
	}

	/** Called right before an emergency leave: wait longer than usual before coming back. */
	public void noteDangerLeave() {
		Config cfg = Config.get();
		dangerLeaves++;
		pendingDelayMs = cfg.reconnectAfterDangerMinutes * 60_000L;
	}

	/** Wait this long on the next disconnect before reconnecting (used by breaks). */
	public void scheduleReturn(long delayMs) {
		pendingDelayMs = delayMs;
	}

	public void cancelPending() {
		nextAttemptAt = 0;
		pendingDelayMs = 0;
	}

	public void tick(MinecraftClient client, boolean controlsEnabled) {
		Config cfg = Config.get();

		// connected: remember the server and reset counters once the connection is stable
		if (client.world != null && client.player != null) {
			reconnecting = false;
			ServerInfo info = client.getCurrentServerEntry();
			String address = info == null || client.isIntegratedServerRunning() ? null : info.address;
			if (!Objects.equals(lastAddress, address)) {
				lastAddress = address;
				attempt = 0;
				dangerLeaves = 0;
				stableTicks = 0;
				cancelPending();
			}
			nextAttemptAt = 0;
			gaveUp = false;
			if (stableTicks < 40_000) stableTicks++;
			if (stableTicks == 1_200) attempt = 0;          // 1 minute stable
			if (stableTicks == 36_000) dangerLeaves = 0;    // 30 minutes stable
			return;
		}
		stableTicks = 0;

		if (client.currentScreen instanceof ConnectScreen) {
			if (!reconnecting) forgetServer();
			return;
		}
		reconnecting = false;
		if (client.currentScreen instanceof TitleScreen) {
			forgetServer();
			return;
		}
		if (!cfg.autoReconnect || lastAddress == null) {
			cancelPending();
			return;
		}

		if (!(client.currentScreen instanceof DisconnectedScreen)) {
			nextAttemptAt = 0;
			return;
		}
		if (!controlsEnabled) return;

		if (dangerLeaves > cfg.maxDangerLeaves) {
			if (!gaveUp) {
				gaveUp = true;
				Alerts.notifyUser("too many emergency leaves in a row, not reconnecting");
			}
			return;
		}

		long now = System.currentTimeMillis();
		if (nextAttemptAt == 0) {
			long delay = pendingDelayMs > 0 ? pendingDelayMs : backoffMs(cfg);
			pendingDelayMs = 0;
			nextAttemptAt = now + delay;
			Alerts.info("reconnecting in " + (delay / 1000) + " s (attempt " + (attempt + 1) + ")");
			return;
		}
		if (now < nextAttemptAt) return;

		nextAttemptAt = 0;
		attempt++;
		reconnecting = true;
		connect(client);
	}

	private void forgetServer() {
		lastAddress = null;
		cancelPending();
	}

	private long backoffMs(Config cfg) {
		int[] steps = cfg.reconnectBackoffSeconds;
		if (steps == null || steps.length == 0) return 60_000L;
		return Math.max(1, steps[Math.min(attempt, steps.length - 1)]) * 1000L;
	}

	private void connect(MinecraftClient client) {
		Alerts.info("connecting to " + lastAddress + " (attempt " + attempt + ")");
		ServerAddress address = ServerAddress.parse(lastAddress);
		ServerInfo info = new ServerInfo("DonutAuto", lastAddress, ServerInfo.ServerType.OTHER);
		ConnectScreen.connect(new TitleScreen(), client, address, info, false, null);
	}
}
