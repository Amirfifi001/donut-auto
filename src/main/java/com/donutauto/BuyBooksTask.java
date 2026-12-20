package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.MerchantScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.village.TradeOffer;
import net.minecraft.village.TradeOfferList;

/**
 * Buys one kind of enchanted book (id + level) from the nearest villager until the target is reached,
 * the villager is out of stock, or the price is above the limit. Walk next to the villager first (WalkTask).
 * Every purchase is verified by counting the books in the inventory.
 */
public class BuyBooksTask implements Task {
	private enum S { FIND, OPEN, WAIT_MENU, WAIT_OFFERS, SELECT, WAIT_RESULT, WAIT_INV }

	private final String enchant;
	private final int level;
	private final int target;
	private final int maxEmeralds;
	private final Guard guard = new Guard(60, 0);

	private S s = S.FIND;
	private VillagerEntity villager;
	private int startCount = -1;
	private int beforeCount;
	private int lastOffers;
	private int stable;
	private int wait;
	private int delay;
	private int tries;

	public BuyBooksTask(String enchant, int level, int target, int maxEmeralds) {
		this.enchant = enchant;
		this.level = level;
		this.target = target;
		this.maxEmeralds = maxEmeralds;
	}

	@Override
	public String name() {
		return "buy " + target + " x " + enchant + " " + level;
	}

	@Override
	public boolean ownsScreens() {
		return true;
	}

	private void enter(S next) {
		s = next;
		guard.reset();
		wait = 0;
	}

	private boolean fail(MinecraftClient client, String why) {
		close(client);
		DonutAutoClient.TASKS.stop(client, name() + ": " + why);
		return false;
	}

	private static void close(MinecraftClient client) {
		if (client.player != null && Gui.screen(client) != null) client.player.closeHandledScreen();
	}

	private int books(ClientPlayerEntity p) {
		int total = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack stack = p.getInventory().getStack(i);
			if (stack.isOf(Items.ENCHANTED_BOOK) && Gui.enchantLevel(stack, true, enchant) == level) total += stack.getCount();
		}
		return total;
	}

	private MerchantScreen merchant(MinecraftClient client, ClientPlayerEntity p) {
		if (client.currentScreen instanceof MerchantScreen ms && ms.getScreenHandler() == p.currentScreenHandler
			&& ms.getScreenHandler().syncId != 0) return ms;
		return null;
	}

	/** The menu vanished or never came: try the villager again a few times, then give up. */
	private boolean reopen(MinecraftClient client, String why) {
		if (++tries > 3) return fail(client, why);
		Alerts.info(name() + ": " + why + ", trying again (" + tries + ")");
		close(client);
		enter(S.FIND);
		return false;
	}

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null) return fail(client, "no world");
		if (startCount < 0) startCount = books(p);
		if (books(p) - startCount >= target) {
			close(client);
			Alerts.notifyUser(name() + ": done");
			return true;
		}

		switch (s) {
			case FIND -> {
				villager = null;
				double best = Double.MAX_VALUE;
				for (VillagerEntity v : client.world.getEntitiesByClass(VillagerEntity.class, p.getBoundingBox().expand(4.0), e -> e.isAlive())) {
					double d = p.squaredDistanceTo(v);
					if (d < best) {
						best = d;
						villager = v;
					}
				}
				if (villager == null) return fail(client, "no villager within 4 blocks");
				enter(S.OPEN);
			}
			case OPEN -> {
				if (villager == null || !villager.isAlive() || p.squaredDistanceTo(villager) > 20.0) {
					return fail(client, "villager gone or too far");
				}
				Vec3d center = villager.getBoundingBox().getCenter();
				Aim.at(p, center);
				if (++wait < 3) return false; // let the new direction reach the server first
				ActionResult r = client.interactionManager.interactEntityAtLocation(p, villager, new EntityHitResult(villager, center), Hand.MAIN_HAND);
				if (!r.isAccepted()) client.interactionManager.interactEntity(p, villager, Hand.MAIN_HAND);
				enter(S.WAIT_MENU);
			}
			case WAIT_MENU -> {
				if (merchant(client, p) != null) {
					lastOffers = -1;
					stable = 0;
					enter(S.WAIT_OFFERS);
				} else if (guard.timedOut()) {
					return reopen(client, "villager menu did not open");
				}
			}
			case WAIT_OFFERS -> {
				MerchantScreen ms = merchant(client, p);
				if (ms == null) return reopen(client, "menu closed");
				int n = ms.getScreenHandler().getRecipes().size();
				if (n != lastOffers) {
					lastOffers = n;
					stable = 0;
				} else {
					stable++;
				}
				if (n > 0 && stable >= 5) enter(S.SELECT);
				else if (guard.timedOut()) return fail(client, "offers did not arrive");
			}
			case SELECT -> {
				MerchantScreen ms = merchant(client, p);
				if (ms == null) return reopen(client, "menu closed");
				if (delay > 0) {
					delay--;
					return false;
				}
				TradeOfferList offers = ms.getScreenHandler().getRecipes();
				int index = -1;
				String skipped = "villager does not sell " + enchant + " " + level;
				for (int i = 0; i < offers.size(); i++) {
					TradeOffer offer = offers.get(i);
					ItemStack sell = offer.getSellItem();
					if (!sell.isOf(Items.ENCHANTED_BOOK) || Gui.enchantCount(sell, true) != 1
						|| Gui.enchantLevel(sell, true, enchant) != level) continue;
					ItemStack a = offer.getDisplayedFirstBuyItem();
					ItemStack b = offer.getDisplayedSecondBuyItem();
					if (offer.isDisabled()) {
						skipped = "out of stock";
						continue;
					}
					if (!a.isOf(Items.EMERALD) || (!b.isEmpty() && !b.isOf(Items.BOOK))) {
						skipped = "unexpected price items: " + Gui.describe(a) + " + " + Gui.describe(b);
						continue;
					}
					if (a.getCount() > maxEmeralds) {
						skipped = "price " + a.getCount() + " is above the limit " + maxEmeralds;
						continue;
					}
					if (Inv.count(p, Items.EMERALD) < a.getCount()) return fail(client, "not enough emeralds");
					if (!b.isEmpty() && Inv.count(p, Items.BOOK) < b.getCount()) return fail(client, "not enough plain books");
					index = i;
					break;
				}
				if (index < 0) {
					close(client);
					Alerts.notifyUser(name() + ": finished early (" + skipped + "), bought " + (books(p) - startCount));
					return true;
				}
				if (Inv.freeSlots(p) < 1) return fail(client, "inventory full");
				beforeCount = books(p);
				if (!Trades.select(client, ms, index)) return fail(client, "could not select the offer");
				enter(S.WAIT_RESULT);
			}
			case WAIT_RESULT -> {
				MerchantScreen ms = merchant(client, p);
				if (ms == null) return reopen(client, "menu closed");
				ItemStack out = ms.getScreenHandler().getSlot(2).getStack();
				if (!out.isEmpty()) {
					if (!out.isOf(Items.ENCHANTED_BOOK) || Gui.enchantLevel(out, true, enchant) != level) {
						return fail(client, "unexpected trade result: " + Gui.describe(out));
					}
					if (!Trades.take(client, ms)) return fail(client, "the click was refused");
					enter(S.WAIT_INV);
				} else if (guard.timedOut()) {
					return fail(client, "the trade result did not appear");
				}
			}
			case WAIT_INV -> {
				if (books(p) > beforeCount) {
					DonutAutoClient.TASKS.markProgress();
					delay = 6;
					enter(S.SELECT);
				} else if (guard.timedOut()) {
					return fail(client, "the inventory did not change after the purchase");
				}
			}
		}
		return false;
	}

	@Override
	public void onPause(MinecraftClient client) {
		close(client);
		enter(S.FIND);
	}

	@Override
	public void onStop(MinecraftClient client) {
		close(client);
	}
}
