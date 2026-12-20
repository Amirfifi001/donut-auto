package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.hit.HitResult;

import java.util.Set;

/**
 * Eats from the hotbar when hungry. While eating it looks straight up so that holding the
 * use key cannot click a chest, villager or button under the crosshair.
 */
public class AutoEat {
	private static final Set<Item> AVOID = Set.of(
		Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE, Items.ROTTEN_FLESH, Items.SPIDER_EYE,
		Items.POISONOUS_POTATO, Items.PUFFERFISH, Items.CHORUS_FRUIT
	);

	private ClientPlayerEntity eatingPlayer;
	private int previousSlot;
	private int foodSlot;
	private Item foodItem;
	private float previousPitch;
	private boolean holdingUse;
	private int ticks;
	private int retryTicks;
	private boolean warnedNoFood;

	public boolean isEating() {
		return eatingPlayer != null;
	}

	/** Call when the world goes away or on panic. */
	public void reset(MinecraftClient client) {
		if (isEating()) finish(client);
	}

	public void tick(MinecraftClient client) {
		Config cfg = Config.get();
		ClientPlayerEntity p = client.player;
		if (!cfg.autoEat || p == null || !p.isAlive() || client.currentScreen != null) {
			reset(client);
			return;
		}

		if (!isEating()) {
			if (retryTicks > 0) {
				retryTicks--;
				return;
			}
			if (p.getHungerManager().getFoodLevel() > cfg.eatBelowFood) {
				warnedNoFood = false;
				return;
			}
			if (p.isUsingItem() || client.options.useKey.isPressed()) return;
			int slot = findFoodSlot(p);
			if (slot < 0) {
				if (!warnedNoFood) {
					warnedNoFood = true;
					Alerts.notifyUser("hungry but there is no food in the hotbar");
				}
				return;
			}
			previousSlot = p.getInventory().selectedSlot;
			previousPitch = p.getPitch();
			foodSlot = slot;
			foodItem = p.getInventory().getStack(slot).getItem();
			p.getInventory().selectedSlot = foodSlot;
			p.setPitch(-90f);
			eatingPlayer = p;
			ticks = 0;
			return;
		}

		ItemStack selected = p.getInventory().getStack(foodSlot);
		if (p != eatingPlayer || p.getInventory().selectedSlot != foodSlot || p.getPitch() != -90f
			|| !selected.isOf(foodItem) || !selected.contains(DataComponentTypes.FOOD)
			|| client.crosshairTarget == null || client.crosshairTarget.getType() != HitResult.Type.MISS) {
			finish(client);
			return;
		}
		ticks++;
		boolean finished = ticks > 5 && !p.isUsingItem();
		if (finished || ticks > 80) {
			finish(client);
			return;
		}
		client.options.useKey.setPressed(true);
		holdingUse = true;
	}

	private void finish(MinecraftClient client) {
		if (holdingUse) client.options.useKey.setPressed(false);
		ClientPlayerEntity p = client.player;
		if (p == eatingPlayer) {
			if (p.getInventory().selectedSlot == foodSlot) p.getInventory().selectedSlot = previousSlot;
			if (p.getPitch() == -90f) p.setPitch(previousPitch);
		}
		holdingUse = false;
		eatingPlayer = null;
		retryTicks = 20;
	}

	private int findFoodSlot(ClientPlayerEntity p) {
		for (int i = 0; i < 9; i++) {
			ItemStack stack = p.getInventory().getStack(i);
			if (stack.isEmpty()) continue;
			if (!stack.contains(DataComponentTypes.FOOD)) continue;
			if (AVOID.contains(stack.getItem())) continue;
			return i;
		}
		return -1;
	}
}
