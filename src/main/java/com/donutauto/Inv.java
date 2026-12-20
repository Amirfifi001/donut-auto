package com.donutauto;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import java.util.function.Predicate;

/** Small inventory helpers (main inventory = slots 0 to 35, hotbar = 0 to 8). */
public final class Inv {
	private Inv() {}

	public static int count(ClientPlayerEntity p, Item item) {
		int total = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack s = p.getInventory().getStack(i);
			if (s.isOf(item)) total += s.getCount();
		}
		return total;
	}

	public static int freeSlots(ClientPlayerEntity p) {
		int free = 0;
		for (int i = 0; i < 36; i++) {
			if (p.getInventory().getStack(i).isEmpty()) free++;
		}
		return free;
	}

	/** First main-inventory slot whose stack matches, or -1. */
	public static int firstSlot(ClientPlayerEntity p, Predicate<ItemStack> test) {
		for (int i = 0; i < 36; i++) {
			ItemStack s = p.getInventory().getStack(i);
			if (!s.isEmpty() && test.test(s)) return i;
		}
		return -1;
	}
}
