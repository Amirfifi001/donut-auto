package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.SignEditScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Buys Bottles o' Enchanting by creating an order in /orders (the real layout was seen in a dump):
 *   /orders -> slot 51 "Your Orders" -> a "New Order" slot -> "New Order" menu:
 *   slot 12 Item (opens "Select Item": slot 50 Search = sign, then click the bottle),
 *   slot 13 Amount (sign), slot 14 Price per item (sign), slot 16 Confirm.
 * Then it waits for "order is complete" in chat and checks that the bottles really arrived.
 * Safety: price and total are capped by the config, an existing bottle order stops the task,
 * and Confirm is clicked at most once (if the answer in chat never comes, the task stops and says so).
 */
public class BuyXpTask implements Task {
	private enum S { OPEN, MENUS, WAIT_PLACED, WAIT_DELIVERY, VERIFY }

	private enum Field { NONE, SEARCH, AMOUNT, PRICE }

	private static final Pattern PLACED = Pattern.compile("You ordered");
	private static final Pattern COMPLETE = Pattern.compile("order is complete", Pattern.CASE_INSENSITIVE);
	private static final int SLOT_ITEM = 12;
	private static final int SLOT_AMOUNT = 13;
	private static final int SLOT_PRICE = 14;
	private static final int SLOT_CONFIRM = 16;
	private static final int SLOT_SEARCH = 50;

	private final int bottles;
	private final int price;
	private final Guard menuGuard = new Guard(600, 0);

	private S s = S.OPEN;
	private Field pending = Field.NONE;
	private boolean searched;
	private boolean amountSet;
	private boolean priceSet;
	private int startBottles = -1;
	private int actedSync = -1;
	private int settleSync = -1;
	private int settleRev = -1;
	private int settleTicks;
	private Screen lastSign;
	private int signTicks;
	private int wait;
	private long deadlineMs;

	private net.minecraft.item.Item item = Items.EXPERIENCE_BOTTLE;
	private String searchWord = "experience";
	private int priceCap = -1;

	/** Generic order of any item: search word as the server's search wants it, price per item. */
	public BuyXpTask(net.minecraft.item.Item item, String searchWord, int count, int price, int priceCap) {
		this(count, price);
		this.item = item;
		this.searchWord = searchWord;
		this.priceCap = priceCap;
	}

	public BuyXpTask(int bottles, int price) {
		this.bottles = bottles;
		this.price = price;
	}

	@Override
	public String name() {
		return "order " + bottles + " " + item.getName().getString() + " at " + price;
	}

	@Override
	public boolean ownsScreens() {
		return true;
	}

	private void enter(S next) {
		s = next;
		wait = 0;
		menuGuard.reset();
	}

	private boolean fail(MinecraftClient client, String why) {
		closeAll(client);
		DonutAutoClient.TASKS.stop(client, name() + ": " + why);
		return false;
	}

	private static void closeAll(MinecraftClient client) {
		if (client.player == null) return;
		if (Gui.screen(client) != null) client.player.closeHandledScreen();
		else if (client.currentScreen instanceof SignEditScreen) client.setScreen(null);
	}

	private int bottlesIn(ClientPlayerEntity p) {
		return Inv.count(p, item);
	}

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null || client.getNetworkHandler() == null) {
			return fail(client, "no world");
		}
		if (startBottles < 0) {
			startBottles = bottlesIn(p);
			Config cfg = Config.get();
			int cap = priceCap > 0 ? priceCap : cfg.maxBottlePrice;
			if (price > cap) return fail(client, "price " + price + " is above the per-item cap " + cap);
			double total = (double) price * bottles * 1.02;
			if (total > cfg.maxOrderSpend) {
				return fail(client, "total about " + Math.round(total) + " is above maxOrderSpend " + cfg.maxOrderSpend);
			}
			if (Inv.freeSlots(p) < (bottles + 63) / 64) return fail(client, "not enough free inventory slots");
		}

		switch (s) {
			case OPEN -> {
				if (Gui.screen(client) != null) {
					closeAll(client);
					return false;
				}
				DonutAutoClient.CHAT.clearUnread();
				client.getNetworkHandler().sendChatCommand("orders");
				enter(S.MENUS);
			}
			case MENUS -> {
				return menus(client, p);
			}
			case WAIT_PLACED -> {
				if (DonutAutoClient.CHAT.poll(PLACED) != null) {
					Alerts.notifyUser(name() + ": order placed");
					closeAll(client);
					long minutes = Math.max(1, Config.get().xpOrderWaitMinutes);
					deadlineMs = System.currentTimeMillis() + minutes * 60_000L;
					enter(S.WAIT_DELIVERY);
				} else if (++wait > 200) {
					return fail(client, "no confirmation in chat; the order may exist, check Your Orders before running again");
				}
			}
			case WAIT_DELIVERY -> {
				DonutAutoClient.TASKS.markProgress();
				// only the Orders menus are ours; never close the owner's own menus (ender chest, crafting table...)
				if (Gui.screen(client) != null && Gui.titleContains(client, "order")) closeAll(client);
				if (DonutAutoClient.CHAT.poll(COMPLETE) != null || bottlesIn(p) - startBottles >= bottles) {
					enter(S.VERIFY);
				} else if (System.currentTimeMillis() > deadlineMs) {
					return fail(client, "the order was not filled in time; it is still open in Your Orders");
				}
			}
			case VERIFY -> {
				if (bottlesIn(p) - startBottles >= bottles) {
					Alerts.notifyUser(name() + ": done, got " + (bottlesIn(p) - startBottles) + " bottles");
					return true;
				}
				if (++wait > 100) {
					return fail(client, "order complete but only " + (bottlesIn(p) - startBottles)
						+ " bottles in the inventory; check Your Orders");
				}
			}
		}
		return false;
	}

	/** Reacts to whichever menu is open now. Each menu instance (syncId) gets exactly one action. */
	private boolean menus(MinecraftClient client, ClientPlayerEntity p) {
		if (menuGuard.timedOut()) return fail(client, "stuck in the orders menus (" + pending + ")");
		if (client.currentScreen instanceof SignEditScreen sign) return sign(client, sign);

		HandledScreen<?> hs = Gui.screen(client);
		if (hs == null) return false;
		ScreenHandler h = hs.getScreenHandler();
		if (h.syncId == 0 || h != p.currentScreenHandler) return false;

		int rev = h.getRevision();
		if (h.syncId != settleSync || rev != settleRev) {
			settleSync = h.syncId;
			settleRev = rev;
			settleTicks = 0;
			return false;
		}
		if (++settleTicks < 6 || !Gui.hasMenuItems(h)) return false;
		if (h.syncId == actedSync) return false;

		String title = hs.getTitle().getString().toLowerCase(Locale.ROOT);
		if (title.contains("your orders")) return yourOrders(client, h);
		if (title.contains("new order")) return newOrder(client, h);
		if (title.contains("select item")) return selectItem(client, h);
		if (title.contains("orders")) return click(client, h, namedSlot(h, "Your Orders"), "no Your Orders button");
		return fail(client, "unexpected menu: " + hs.getTitle().getString());
	}

	private static int namedSlot(ScreenHandler h, String name) {
		List<Integer> ids = Gui.findSlots(h, st -> st.getName().getString().strip().equalsIgnoreCase(name));
		return ids.isEmpty() ? -1 : ids.get(0);
	}

	private boolean click(MinecraftClient client, ScreenHandler h, int slotId, String missing) {
		if (slotId < 0) return fail(client, missing);
		if (!Gui.click(client, h.syncId, slotId, 0, SlotActionType.PICKUP)) return false;
		actedSync = h.syncId;
		menuGuard.reset();
		return false;
	}

	private boolean yourOrders(MinecraftClient client, ScreenHandler h) {
		if (!Gui.findSlots(h, st -> st.isOf(item)).isEmpty()) {
			return fail(client, "you already have an XP bottle order; wait for it or cancel it first");
		}
		return click(client, h, namedSlot(h, "New Order"), "no free order slot");
	}

	private boolean selectItem(MinecraftClient client, ScreenHandler h) {
		if (!searched) {
			pending = Field.SEARCH;
			ItemStack search = h.getSlot(SLOT_SEARCH).getStack();
			if (!search.isOf(Items.SPYGLASS)) return fail(client, "the search button is not where expected (slot " + SLOT_SEARCH + ")");
			return click(client, h, SLOT_SEARCH, "no search button");
		}
		List<Integer> bottleSlots = Gui.findSlots(h, st -> st.isOf(item));
		if (bottleSlots.isEmpty()) return fail(client, "the search did not show Bottle o' Enchanting");
		return click(client, h, bottleSlots.get(0), "no bottle");
	}

	private boolean newOrder(MinecraftClient client, ScreenHandler h) {
		if (h.slots.size() < 17) return fail(client, "the New Order menu has an unexpected size");
		if (!h.getSlot(SLOT_ITEM).getStack().isOf(item)) {
			return click(client, h, SLOT_ITEM, "no item button");
		}
		if (!amountSet) {
			pending = Field.AMOUNT;
			return click(client, h, SLOT_AMOUNT, "no amount button");
		}
		if (!priceSet) {
			pending = Field.PRICE;
			return click(client, h, SLOT_PRICE, "no price button");
		}
		String priceLore = String.join(" ", Gui.lore(h.getSlot(SLOT_PRICE).getStack()));
		String confirmLore = String.join(" ", Gui.lore(h.getSlot(SLOT_CONFIRM).getStack()));
		if (priceLore.contains("($0)") || confirmLore.contains("Total: $0")) {
			return fail(client, "the price did not register (" + priceLore + ")");
		}
		if (!h.getSlot(SLOT_CONFIRM).getStack().getName().getString().equalsIgnoreCase("Confirm")) {
			return fail(client, "the Confirm button is not where expected");
		}
		Alerts.info(name() + ": confirming, " + confirmLore);
		DonutAutoClient.CHAT.clearUnread();
		if (!Gui.click(client, h.syncId, SLOT_CONFIRM, 0, SlotActionType.PICKUP)) return false;
		actedSync = h.syncId;
		enter(S.WAIT_PLACED);
		return false;
	}

	/** Types the pending text into the sign, then closes it like a player pressing Done. */
	private boolean sign(MinecraftClient client, SignEditScreen sign) {
		if (sign != lastSign) {
			lastSign = sign;
			signTicks = 0;
		}
		signTicks++;
		if (signTicks == 10) {
			String text = switch (pending) {
				case SEARCH -> searchWord;
				case AMOUNT -> String.valueOf(bottles);
				case PRICE -> String.valueOf(price);
				default -> null;
			};
			if (text == null) return fail(client, "a sign opened that we did not expect");
			for (int i = 0; i < 16; i++) sign.keyPressed(GLFW.GLFW_KEY_BACKSPACE, 0, 0);
			for (char c : text.toCharArray()) sign.charTyped(c, 0);
		} else if (signTicks == 14) {
			switch (pending) {
				case SEARCH -> searched = true;
				case AMOUNT -> amountSet = true;
				case PRICE -> priceSet = true;
				default -> {
				}
			}
			pending = Field.NONE;
			sign.close();
			menuGuard.reset();
		} else if (signTicks > 60) {
			return fail(client, "the sign did not close");
		}
		return false;
	}

	@Override
	public void onPause(MinecraftClient client) {
		if (s == S.OPEN || s == S.MENUS) {
			closeAll(client);
			searched = false;
			amountSet = false;
			priceSet = false;
			pending = Field.NONE;
			actedSync = -1;
			enter(S.OPEN);
		}
	}

	@Override
	public void onStop(MinecraftClient client) {
		closeAll(client);
	}
}
