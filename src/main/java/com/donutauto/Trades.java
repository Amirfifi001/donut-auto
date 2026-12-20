package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.MerchantScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.SelectMerchantTradeC2SPacket;
import net.minecraft.screen.MerchantScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.village.TradeOffer;
import net.minecraft.village.TradeOfferList;

/** Reading and buying villager trades. Buying only through the normal trade screen. */
public final class Trades {
	private Trades() {}

	public static String describeOffers(MerchantScreen screen) {
		TradeOfferList offers = screen.getScreenHandler().getRecipes();
		StringBuilder report = new StringBuilder();
		int index = 0;
		for (TradeOffer offer : offers) {
			ItemStack first = offer.getDisplayedFirstBuyItem();
			ItemStack second = offer.getDisplayedSecondBuyItem();
			report.append("  #").append(index++).append(": ")
				.append(Gui.describe(offer.getSellItem()))
				.append("  <-  ").append(Gui.describe(first));
			if (!second.isEmpty()) report.append("  +  ").append(Gui.describe(second));
			report.append("  [uses: ").append(offer.getUses()).append('/').append(offer.getMaxUses()).append(']')
				.append(offer.isDisabled() ? " [out of stock]" : "")
				.append('\n');
		}
		return report.toString();
	}

	/**
	 * Selects trade #index and takes the result with a shift-click, like a player.
	 * The caller must check beforehand: right trade, price under the limit, free inventory slots,
	 * and afterwards verify the inventory really changed.
	 */
	public static boolean buy(MinecraftClient client, MerchantScreen screen, int index) {
		if (client.getNetworkHandler() == null || client.player == null || client.interactionManager == null) return false;
		MerchantScreenHandler handler = screen.getScreenHandler();
		TradeOfferList offers = handler.getRecipes();
		if (index < 0 || index >= offers.size()) return false;
		if (offers.get(index).isDisabled()) return false;

		if (!select(client, screen, index)) return false;
		return Gui.click(client, handler.syncId, 2, 0, SlotActionType.QUICK_MOVE);
	}

	/** Step 1 of a purchase: select the offer. The result slot fills a moment later. */
	public static boolean select(MinecraftClient client, MerchantScreen screen, int index) {
		if (client.getNetworkHandler() == null || client.player == null) return false;
		MerchantScreenHandler handler = screen.getScreenHandler();
		TradeOfferList offers = handler.getRecipes();
		if (index < 0 || index >= offers.size() || offers.get(index).isDisabled()) return false;
		handler.setRecipeIndex(index);
		handler.switchTo(index);
		client.getNetworkHandler().sendPacket(new SelectMerchantTradeC2SPacket(index));
		return true;
	}

	/** Step 2: shift-click the result slot, only when something is in it. */
	public static boolean take(MinecraftClient client, MerchantScreen screen) {
		MerchantScreenHandler handler = screen.getScreenHandler();
		if (!handler.getSlot(2).hasStack()) return false;
		return Gui.click(client, handler.syncId, 2, 0, SlotActionType.QUICK_MOVE);
	}
}
