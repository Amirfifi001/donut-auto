package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;

/**
 * Turns all emerald blocks of the inventory into emeralds with the 2x2 crafting grid of the player's own inventory
 * (no crafting table needed, no screen opened): pick the whole stack, drop it into grid slot 1, shift-click the result.
 * Needs free inventory slots (each block gives 9 emeralds).
 */
public class CraftEmeraldTask implements Task {
	private enum S { PICK, PLACE, TAKE, CHECK }

	private static final int GRID_SLOT = 1;
	private static final int RESULT_SLOT = 0;

	private final Guard guard = new Guard(400, 0);
	private S s = S.PICK;
	private int slotId = -1;
	private int wait;
	private int startEmeralds = -1;
	private int blocksBefore;

	@Override
	public String name() {
		return "craft emerald blocks into emeralds";
	}

	private boolean fail(MinecraftClient client, String why) {
		DonutAutoClient.TASKS.stop(client, name() + ": " + why);
		return false;
	}

	private static int slotIdOf(int inventoryIndex) {
		// player screen handler: hotbar 0..8 are slots 36..44, main inventory 9..35 are slots 9..35
		return inventoryIndex < 9 ? 36 + inventoryIndex : inventoryIndex;
	}

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null) return fail(client, "no world");
		if (Gui.screen(client) != null) {
			p.closeHandledScreen();
			return false;
		}
		if (guard.timedOut()) return fail(client, "timeout (" + s + ")");
		if (startEmeralds < 0) startEmeralds = Inv.count(p, Items.EMERALD);
		var handler = p.playerScreenHandler;

		switch (s) {
			case PICK -> {
				int idx = Inv.firstSlot(p, st -> st.isOf(Items.EMERALD_BLOCK));
				if (idx < 0) {
					Alerts.notifyUser(name() + ": done, " + (Inv.count(p, Items.EMERALD) - startEmeralds) + " emeralds made");
					return true;
				}
				if (Inv.freeSlots(p) < 2) return fail(client, "not enough free inventory slots");
				if (!handler.getCursorStack().isEmpty()) return fail(client, "the cursor is not empty");
				slotId = slotIdOf(idx);
				blocksBefore = Inv.count(p, Items.EMERALD_BLOCK);
				client.interactionManager.clickSlot(0, slotId, 0, SlotActionType.PICKUP, p);
				wait = 0;
				s = S.PLACE;
			}
			case PLACE -> {
				if (++wait < 4) return false;
				if (!handler.getCursorStack().isOf(Items.EMERALD_BLOCK)) return fail(client, "could not pick up the emerald blocks");
				client.interactionManager.clickSlot(0, GRID_SLOT, 0, SlotActionType.PICKUP, p);
				wait = 0;
				s = S.TAKE;
			}
			case TAKE -> {
				if (++wait < 6) return false;
				if (!handler.getSlot(RESULT_SLOT).getStack().isOf(Items.EMERALD)) return fail(client, "the crafting result is not emeralds");
				client.interactionManager.clickSlot(0, RESULT_SLOT, 0, SlotActionType.QUICK_MOVE, p);
				wait = 0;
				s = S.CHECK;
			}
			case CHECK -> {
				if (++wait < 8) return false;
				if (!handler.getCursorStack().isEmpty() || !handler.getSlot(GRID_SLOT).getStack().isEmpty()) {
					// something is still in the grid or on the cursor: put it back into the inventory
					if (!handler.getCursorStack().isEmpty()) client.interactionManager.clickSlot(0, slotId, 0, SlotActionType.PICKUP, p);
					else client.interactionManager.clickSlot(0, GRID_SLOT, 0, SlotActionType.QUICK_MOVE, p);
					wait = 0;
					return false;
				}
				DonutAutoClient.TASKS.markProgress();
				guard.reset();
				s = S.PICK;
			}
		}
		return false;
	}
}
