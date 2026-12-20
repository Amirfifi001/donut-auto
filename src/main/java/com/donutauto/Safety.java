package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;

/** Watches for danger every tick. Danger = leave the server immediately. */
public class Safety {
	private static boolean leaving;
	private float lastHealth = -1f;
	private Vec3d lastPos;

	public void reset() {
		lastHealth = -1f;
		lastPos = null;
		leaving = false;
	}

	/** @return true if an emergency leave was triggered this tick */
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		ClientWorld w = client.world;
		if (p == null || w == null) return false;
		Config cfg = Config.get();

		float hp = p.getHealth();
		boolean damaged = lastHealth >= 0 && hp < lastHealth;
		lastHealth = hp;

		if (cfg.leaveOnDamage && damaged) {
			emergencyLeave(client, "took damage (health " + hp + ")");
			return true;
		}
		if (hp <= cfg.minHealth) {
			emergencyLeave(client, "health too low (" + hp + ")");
			return true;
		}

		// moved a long way in one tick: admin teleport, wrong /home, portal...
		Vec3d pos = p.getPos();
		if (lastPos != null && cfg.teleportAlertBlocks > 0 && DonutAutoClient.POSTJOIN.isReady()
			&& DonutAutoClient.TASKS.isRunning() && pos.distanceTo(lastPos) > cfg.teleportAlertBlocks) {
			Alerts.notifyUser("moved " + (int) pos.distanceTo(lastPos) + " blocks in one tick (teleport?)");
			DonutAutoClient.TASKS.stop(client, "unexpected teleport");
		}
		lastPos = pos;

		for (PlayerEntity other : w.getPlayers()) {
			if (other == p) continue;
			String name = other.getName().getString();
			if (isFriend(cfg, name)) continue;
			double distance = p.distanceTo(other);
			if (distance <= cfg.dangerRadius) {
				emergencyLeave(client, "player " + name + " nearby (" + (int) distance + " blocks)");
				return true;
			}
		}
		return false;
	}

	private static boolean isFriend(Config cfg, String name) {
		for (String f : cfg.friends) {
			if (f.equalsIgnoreCase(name)) return true;
		}
		return false;
	}

	public static void emergencyLeave(MinecraftClient client, String reason) {
		// the world stays loaded for a few ticks after disconnect(): count one leave only
		ClientPlayNetworkHandler handler = client.getNetworkHandler();
		if (leaving || handler == null) return;
		leaving = true;
		Alerts.notifyUser("EMERGENCY LEAVE: " + reason);
		DonutAutoClient.RECONNECT.noteDangerLeave();
		handler.getConnection().disconnect(Text.literal("DonutAuto: " + reason));
	}
}
