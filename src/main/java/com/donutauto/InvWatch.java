package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;

/** Tells the owner once when the inventory is full (and again after it was freed and filled again). */
public class InvWatch {
	private int ticks;
	private boolean alerted;

	public void tick(MinecraftClient client) {
		if (!Config.get().alertInventoryFull) return;
		if (++ticks % 100 != 0) return;
		ClientPlayerEntity p = client.player;
		if (p == null) return;
		boolean full = Inv.freeSlots(p) == 0;
		if (full && !alerted) {
			alerted = true;
			Alerts.notifyUser("inventory is full");
		} else if (!full) {
			alerted = false;
		}
	}
}
