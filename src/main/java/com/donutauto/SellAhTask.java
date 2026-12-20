package com.donutauto;

import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.SlotActionType;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Lists shulker boxes on the auction house the same way a player does: hold the box and type
 * "/ah sell <price>". Each sale is checked by counting the shulker boxes in the inventory.
 * Stops (and says why, with the last chat lines) if the count does not drop, or if a menu opens.
 */
public class SellAhTask implements Task {
	private enum S { PICK, WAIT_HAND, WAIT_RESULT }

	public static final Pattern PRICE = Pattern.compile("\\d+(\\.\\d+)?[kKmMbB]?");

	private final int count;
	private final String price;

	private S s = S.PICK;
	private int sold;
	private int wait;
	private int before;

	public SellAhTask(int count, String price) {
		this.count = count;
		this.price = price;
	}

	@Override
	public String name() {
		return "sell " + count + " shulkers on AH at " + price;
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

	static boolean isShulker(ItemStack st) {
		return !st.isEmpty() && st.getItem() instanceof BlockItem bi && bi.getBlock() instanceof ShulkerBoxBlock;
	}

	private static int shulkers(ClientPlayerEntity p) {
		int n = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack st = p.getInventory().getStack(i);
			if (isShulker(st)) n += st.getCount();
		}
		return n;
	}

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null || client.getNetworkHandler() == null) {
			return fail(client, "no world");
		}
		if (Gui.screen(client) != null && s != S.WAIT_RESULT) {
			p.closeHandledScreen();
			return false;
		}

		switch (s) {
			case PICK -> {
				if (sold >= count) {
					Alerts.notifyUser(name() + ": done, listed " + sold);
					return true;
				}
				int idx = Inv.firstSlot(p, SellAhTask::isShulker);
				if (idx < 0) {
					Alerts.notifyUser(name() + ": no more shulker boxes in the inventory, listed " + sold);
					return true;
				}
				int hand = p.getInventory().selectedSlot;
				if (idx < 9) {
					p.getInventory().selectedSlot = idx;
				} else {
					// swap the box into the selected hotbar slot, like pressing the hotbar number over it
					client.interactionManager.clickSlot(0, idx, hand, SlotActionType.SWAP, p);
				}
				wait = 0;
				s = S.WAIT_HAND;
			}
			case WAIT_HAND -> {
				if (++wait < (sold > 0 ? 20 : 6)) return false;
				if (!isShulker(p.getMainHandStack())) return fail(client, "could not get a shulker box into the hand");
				before = shulkers(p);
				DonutAutoClient.CHAT.clearUnread();
				client.getNetworkHandler().sendChatCommand("ah sell " + price);
				wait = 0;
				s = S.WAIT_RESULT;
			}
			case WAIT_RESULT -> {
				if (Gui.screen(client) != null) {
					String title = Gui.screen(client).getTitle().getString();
					return fail(client, "a menu opened after /ah sell: \"" + title + "\" (run /donutauto dumpnext 2 and send me the file)");
				}
				if (shulkers(p) < before) {
					sold++;
					DonutAutoClient.TASKS.markProgress();
					Alerts.info(name() + ": listed " + sold + "/" + count);
					wait = 0;
					s = S.PICK;
					return false;
				}
				if (++wait > 100) {
					List<String> chat = DonutAutoClient.CHAT.last(3);
					return fail(client, "the shulker box was not taken; chat said: " + chat);
				}
			}
		}
		return false;
	}
}
