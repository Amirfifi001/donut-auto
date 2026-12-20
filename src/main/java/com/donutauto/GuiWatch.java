package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.MerchantScreen;
import net.minecraft.screen.ScreenHandler;

/**
 * "/donutauto dumpnext [count]": the next menu(s) you open are written to a file once their
 * contents have arrived. This shows us the real layout of /ah, orders, anvils, villagers...
 */
public class GuiWatch {
	private static final int STABLE_TICKS = 15;
	private static final int MAX_WAIT_TICKS = 100;

	private int armed;
	private HandledScreen<?> observed;
	private int lastRevision;
	private int lastOfferCount;
	private int stableTicks;
	private int elapsedTicks;
	private boolean captured;
	private String lastScreenClass = "none";

	public void arm(int count) {
		armed = Math.max(0, count);
		observed = null;
	}

	public int armed() {
		return armed;
	}

	public void tick(MinecraftClient client) {
		if (armed <= 0) return;
		String screenClass = client.currentScreen == null ? "none" : client.currentScreen.getClass().getName();
		if (!screenClass.equals(lastScreenClass)) {
			lastScreenClass = screenClass;
			if (client.currentScreen != null && !(client.currentScreen instanceof HandledScreen<?>)) {
				Gui.note("screen opened: " + screenClass + " | title: " + client.currentScreen.getTitle().getString());
			}
		}
		HandledScreen<?> screen = Gui.screen(client);
		if (screen == null || client.world == null || client.player == null || !client.player.isAlive()) {
			observed = null;
			return;
		}
		ScreenHandler handler = screen.getScreenHandler();
		if (handler.syncId == 0 || handler != client.player.currentScreenHandler) return;
		int revision = handler.getRevision();
		int offerCount = screen instanceof MerchantScreen merchant ? merchant.getScreenHandler().getRecipes().size() : -1;
		if (screen != observed) {
			observed = screen;
			lastRevision = revision;
			lastOfferCount = offerCount;
			stableTicks = 0;
			elapsedTicks = 0;
			captured = false;
			return;
		}
		if (captured) return;
		elapsedTicks++;
		if (revision != lastRevision || offerCount != lastOfferCount) {
			lastRevision = revision;
			lastOfferCount = offerCount;
			stableTicks = 0;
		} else {
			stableTicks++;
		}
		boolean settled = stableTicks >= STABLE_TICKS && (offerCount >= 0 ? offerCount > 0 : Gui.hasMenuItems(handler));
		if (!settled && elapsedTicks < MAX_WAIT_TICKS) return;
		captured = true;
		String file = Gui.dump(screen, settled);
		if (file != null) {
			armed--;
			Alerts.notifyLocal("menu saved to config/" + file + " (" + armed + " left)"
				+ (settled ? "" : " | may be empty or incomplete"));
		}
	}
}
