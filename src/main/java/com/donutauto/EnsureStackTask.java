package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;

/** Buys on the AH only what is still missing: needs `stacks` full stacks of the item in the inventory. */
public class EnsureStackTask implements Task {
	private final String term;
	private final String itemId;
	private final Item item;
	private final int stacks;
	private final long maxPrice;
	private BuyStackTask inner;
	private boolean started;

	public EnsureStackTask(String term, String itemId, Item item, int stacks, long maxPrice) {
		this.term = term;
		this.itemId = itemId;
		this.item = item;
		this.stacks = stacks;
		this.maxPrice = maxPrice;
	}

	@Override
	public String name() {
		return "ensure " + stacks + " stack(s) of " + itemId;
	}

	@Override
	public boolean ownsScreens() {
		return true;
	}

	@Override
	public void onStop(MinecraftClient client) {
		if (inner != null) inner.onStop(client);
	}

	@Override
	public boolean tick(MinecraftClient client) {
		if (client.player == null) return false;
		if (!started) {
			started = true;
			int have = Inv.count(client.player, item);
			// emerald blocks: loose emeralds in the inventory count too (9 per block)
			if (item == net.minecraft.item.Items.EMERALD_BLOCK) have += Inv.count(client.player, net.minecraft.item.Items.EMERALD) / 9;
			int need = stacks * item.getMaxCount() - have;
			if (need <= 0) {
				Alerts.notifyUser(name() + ": already enough in the inventory, nothing to buy");
				return true;
			}
			int toBuy = (need + item.getMaxCount() - 1) / item.getMaxCount();
			inner = new BuyStackTask(term, itemId, need < item.getMaxCount() ? 1 : toBuy, maxPrice);
			if (need < item.getMaxCount()) inner.minCount(need); // a part stack is enough: do not insist on a full one
		}
		return inner.tick(client);
	}
}
