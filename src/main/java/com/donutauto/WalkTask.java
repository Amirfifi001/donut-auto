package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.Vec3d;

/** Walks to a named location. Stops everything if the place is unknown, in another dimension, or unreachable. */
public class WalkTask implements Task {
	private final String locationName;
	private final Walker walker = new Walker();
	private ClientWorld startWorld;

	public WalkTask(String locationName) {
		this.locationName = locationName;
	}

	@Override
	public String name() {
		return "walk to " + locationName;
	}

	@Override
	public boolean tick(MinecraftClient client) {
		if (startWorld != null && client.world != startWorld) {
			DonutAutoClient.TASKS.stop(client, "world changed while walking to " + locationName);
			return false;
		}
		if (startWorld == null) {
			Config.Loc loc = Config.get().locations.get(locationName);
			if (loc == null) {
				DonutAutoClient.TASKS.stop(client, "unknown location: " + locationName);
				return false;
			}
			if (client.world == null || !client.world.getRegistryKey().getValue().toString().equals(loc.dim)) {
				DonutAutoClient.TASKS.stop(client, "location " + locationName + " is in another dimension");
				return false;
			}
			walker.start(new Vec3d(loc.x, loc.y, loc.z), 1.5, 20 * 90);
			startWorld = client.world;
		}

		Walker.Result r = walker.tick(client);
		DonutAutoClient.TASKS.markProgress();
		switch (r) {
			case ARRIVED -> {
				Alerts.info("arrived at " + locationName);
				return true;
			}
			case FAILED -> {
				DonutAutoClient.TASKS.stop(client, "walking to " + locationName + " failed: " + walker.failReason());
				return false;
			}
			default -> {
				return false;
			}
		}
	}

	@Override
	public void onPause(MinecraftClient client) {
		walker.pause(client);
	}

	@Override
	public void onStop(MinecraftClient client) {
		walker.release(client);
	}
}
