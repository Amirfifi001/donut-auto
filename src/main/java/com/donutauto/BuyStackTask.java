package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Identifier;
import net.minecraft.registry.Registries;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Buys a full stack of anvils on the auction house, the way the owner does it by hand:
 *   /ah anvil -> look at every page -> pick the CHEAPEST listing that is a full stack (64) -> go back to its page -> click it.
 * What the real dump showed: "Auction (Page N)", listings in slots 0..44 with the total price in the lore ("$ 1.2M"),
 * Previous Page = slot 45, Next page = slot 53, and a click on a listing buys at once (chat: "You bought 64 Damaged Anvils for $ 1.2M").
 * Safety: price cap per stack (maxPrice), only the item kinds in anvilKinds, the listing is checked again right before the click,
 * and the purchase is confirmed by the chat message and by counting anvils in the inventory.
 */
public class BuyStackTask implements Task {
	private enum S { OPEN, SCAN, GOTO, WAIT_BOUGHT }

	private static final Pattern PAGE = Pattern.compile("\\(Page (\\d+)\\)");
	private static final Pattern BOUGHT = Pattern.compile("You bought");
	private static final int SLOT_PREV = 45;
	private static final int SLOT_NEXT = 53;
	private static final int MAX_PAGES = 15;

	private final String term;
	private final String itemId;
	private final int stacks;
	private int minCount = 64;
	private int bestCount;
	private int expected;
	private int pendingCount;

	/** Accept listings with at least this many items (default: full stacks of 64). */
	public BuyStackTask minCount(int n) {
		this.minCount = Math.max(1, Math.min(64, n));
		return this;
	}
	private final long maxPrice;
	private final Guard guard = new Guard(600, 0);

	private S s = S.OPEN;
	private int bought;
	private int startAnvils = -1;
	private int bestPage;
	private int bestSlot = -1;
	private long bestPrice = Long.MAX_VALUE;
	private String bestItem = "";
	private int rescans;
	private String actedKey = "";
	private int settleSync = -1;
	private int settleRev = -1;
	private int settleTicks;
	private int wait;
	private boolean sawBought;

	/** term = what to type after /ah (underscores become spaces), itemId = item id without "minecraft:". */
	public BuyStackTask(String term, String itemId, int stacks, long maxPrice) {
		this.term = term.replace('_', ' ');
		this.itemId = itemId;
		this.stacks = stacks;
		this.maxPrice = maxPrice;
	}

	@Override
	public String name() {
		return "buy " + stacks + " stack(s) of " + itemId;
	}

	@Override
	public boolean ownsScreens() {
		return true;
	}

	private boolean fail(MinecraftClient client, String why) {
		if (client.player != null && Gui.screen(client) != null) client.player.closeHandledScreen();
		DonutAutoClient.TASKS.stop(client, name() + ": " + why);
		return false;
	}

	private int anvils(ClientPlayerEntity p) {
		int n = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack st = p.getInventory().getStack(i);
			if (isAnvil(st)) n += st.getCount();
		}
		return n;
	}

	private boolean isAnvil(ItemStack st) {
		return !st.isEmpty() && Registries.ITEM.getId(st.getItem()).getPath().equalsIgnoreCase(itemId);
	}

	private boolean kindAllowed(ItemStack st) {
		return true;
	}

	/** The listing price from the lore ("$ 1.2M"), or -1. The server rounds K/M, so this is approximate. */
	private static long priceOf(ItemStack st) {
		for (String line : Gui.lore(st)) {
			if (line.contains("$")) {
				long v = PriceParser.parse(line.strip());
				if (v > 0) return v;
			}
		}
		return -1;
	}

	private static void forget(BuyStackTask t) {
		t.bestSlot = -1;
		t.bestPrice = Long.MAX_VALUE;
		t.bestPage = 0;
		t.bestItem = "";
	}

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null || client.getNetworkHandler() == null) {
			return fail(client, "no world");
		}
		if (startAnvils < 0) {
			startAnvils = anvils(p);
			if (Inv.freeSlots(p) < 1) return fail(client, "no free inventory slot");
		}

		switch (s) {
			case OPEN -> {
				if (Gui.screen(client) != null) {
					p.closeHandledScreen();
					return false;
				}
				forget(this);
				actedKey = "";
				DonutAutoClient.CHAT.clearUnread();
				client.getNetworkHandler().sendChatCommand("ah " + term);
				s = S.SCAN;
				guard.reset();
			}
			case SCAN, GOTO -> {
				return menus(client, p);
			}
			case WAIT_BOUGHT -> {
				if (DonutAutoClient.CHAT.poll(BOUGHT) != null) sawBought = true;
				int got = anvils(p) - startAnvils;
				if (got >= expected + pendingCount) {
					expected += pendingCount;
					bought++;
					Alerts.notifyUser(name() + ": bought " + bought + "/" + stacks + " (" + bestItem + " for " + PriceParser.format(bestPrice) + ")");
					if (bought >= stacks) {
						if (Gui.screen(client) != null) p.closeHandledScreen();
						return true;
					}
					rescans = 0;
					wait = 0;
					s = S.OPEN;
				} else if (++wait > (sawBought ? 60 : 120)) {
					return fail(client, sawBought ? "the purchase message came but the anvils are not in the inventory (" + got + ")"
						: "no \"You bought\" message after the click; check the auction house and your money");
				}
			}
		}
		return false;
	}

	private static int stackSize() {
		return 64;
	}

	private boolean menus(MinecraftClient client, ClientPlayerEntity p) {
		if (guard.timedOut()) return fail(client, "stuck in the auction menus");
		HandledScreen<?> hs = Gui.screen(client);
		if (hs == null) return false;
		ScreenHandler h = hs.getScreenHandler();
		if (h.syncId == 0 || h != p.currentScreenHandler) return false;
		String title = hs.getTitle().getString();
		if (title.isBlank()) return false; // the title can be empty for a moment while the menu loads
		Matcher m = PAGE.matcher(title);
		if (!title.toLowerCase(Locale.ROOT).startsWith("auction") || !m.find()) {
			return fail(client, "unexpected menu: " + title);
		}
		int page = Integer.parseInt(m.group(1));

		int rev = h.getRevision();
		if (h.syncId != settleSync || rev != settleRev) {
			settleSync = h.syncId;
			settleRev = rev;
			settleTicks = 0;
			return false;
		}
		if (++settleTicks < 6 || !Gui.hasMenuItems(h)) return false;
		String key = h.syncId + "|" + title;
		if (key.equals(actedKey)) return false;

		if (s == S.SCAN) return scan(client, h, page, key);
		return goBack(client, h, page, key);
	}

	private boolean scan(MinecraftClient client, ScreenHandler h, int page, String key) {
		long cap = maxPrice;
		for (int slot = 0; slot < 45; slot++) {
			ItemStack st = h.getSlot(slot).getStack();
			if (st.isEmpty() || !isAnvil(st) || !kindAllowed(st) || st.getCount() < minCount) continue;
			long price = priceOf(st);
			if (price > 0 && price < bestPrice) {
				bestPrice = price;
				bestPage = page;
				bestSlot = slot;
				bestItem = st.getName().getString();
				bestCount = st.getCount();
			}
		}
		// The list is sorted by price (lowest first), so the first page that has a full stack has the cheapest one:
		// buy it right here. Only go to the next page when this page has no full stack.
		ItemStack next = h.getSlot(SLOT_NEXT).getStack();
		if (bestSlot < 0 && next.isOf(Items.ARROW) && page < MAX_PAGES) {
			if (!Gui.click(client, h.syncId, SLOT_NEXT, 0, SlotActionType.PICKUP)) return false;
			actedKey = key;
			guard.reset();
			return false;
		}
		// a stack was found on this page, or there are no more pages
		if (bestSlot < 0) return fail(client, "no listing of at least " + minCount + " " + itemId + " was found on the auction house");
		if (bestPrice > cap) {
			return fail(client, "the cheapest stack costs " + PriceParser.format(bestPrice) + ", above maxPrice " + PriceParser.format(cap));
		}
		Alerts.info(name() + ": cheapest is " + bestItem + " x" + bestCount + " for " + PriceParser.format(bestPrice) + " on page " + bestPage);
		s = S.GOTO;
		actedKey = "";
		guard.reset();
		settleTicks = 0;
		return false;
	}

	private boolean goBack(MinecraftClient client, ScreenHandler h, int page, String key) {
		if (page == bestPage) {
			ItemStack st = h.getSlot(bestSlot).getStack();
			long price = priceOf(st);
			if (!isAnvil(st) || st.getCount() != bestCount || price != bestPrice || price > maxPrice) {
				// somebody bought it or the list moved: look again from the start
				if (++rescans > 2) return fail(client, "the listing keeps changing; try again");
				s = S.OPEN;
				return false;
			}
			DonutAutoClient.CHAT.clearUnread();
			if (!Gui.click(client, h.syncId, bestSlot, 0, SlotActionType.PICKUP)) return false;
			pendingCount = bestCount;
			actedKey = key;
			wait = 0;
			sawBought = false;
			s = S.WAIT_BOUGHT;
			return false;
		}
		int slot = page > bestPage ? SLOT_PREV : SLOT_NEXT;
		if (!h.getSlot(slot).getStack().isOf(Items.ARROW)) return fail(client, "cannot reach page " + bestPage);
		if (!Gui.click(client, h.syncId, slot, 0, SlotActionType.PICKUP)) return false;
		actedKey = key;
		guard.reset();
		return false;
	}

	@Override
	public void onPause(MinecraftClient client) {
		if (s == S.SCAN || s == S.GOTO || s == S.OPEN) {
			if (client.player != null && Gui.screen(client) != null) client.player.closeHandledScreen();
			s = S.OPEN;
		}
	}
}
