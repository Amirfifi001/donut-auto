package com.donutauto;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.MerchantScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Menu helpers: read what is in an open menu and click safely.
 * Every click checks that the menu is still the one we expect (syncId) and that nothing is on the cursor.
 */
public final class Gui {
	private Gui() {}

	public static HandledScreen<?> screen(MinecraftClient client) {
		return client.currentScreen instanceof HandledScreen<?> hs ? hs : null;
	}

	public static boolean titleContains(MinecraftClient client, String part) {
		HandledScreen<?> hs = screen(client);
		return hs != null && hs.getTitle().getString().toLowerCase(Locale.ROOT).contains(part.toLowerCase(Locale.ROOT));
	}

	private static boolean isMenuSlot(Slot slot) {
		return !(slot.inventory instanceof PlayerInventory);
	}

	public static boolean hasMenuItems(ScreenHandler handler) {
		return handler.slots.stream().anyMatch(slot -> isMenuSlot(slot) && slot.hasStack());
	}

	/** Slot ids in the menu part (not the player inventory) whose stack matches. */
	public static List<Integer> findSlots(ScreenHandler handler, Predicate<ItemStack> test) {
		List<Integer> found = new ArrayList<>();
		for (Slot slot : handler.slots) {
			if (isMenuSlot(slot) && slot.hasStack() && test.test(slot.getStack())) found.add(slot.id);
		}
		return found;
	}

	// ---------- reading items ----------

	public static String itemId(ItemStack stack) {
		return Registries.ITEM.getId(stack.getItem()).toString();
	}

	public static List<String> lore(ItemStack stack) {
		List<String> lines = new ArrayList<>();
		LoreComponent lore = stack.get(DataComponentTypes.LORE);
		if (lore == null) return lines;
		for (Text line : lore.lines()) lines.add(line.getString());
		return lines;
	}

	public static String enchants(ItemStack stack) {
		StringBuilder sb = new StringBuilder();
		append(sb, stack.get(DataComponentTypes.ENCHANTMENTS));
		append(sb, stack.get(DataComponentTypes.STORED_ENCHANTMENTS));
		return sb.toString().trim();
	}

	private static void append(StringBuilder sb, ItemEnchantmentsComponent comp) {
		if (comp == null) return;
		for (var entry : comp.getEnchantmentEntries()) {
			String id = entry.getKey().getKey().map(k -> k.getValue().getPath()).orElse("?");
			sb.append(id).append(':').append(entry.getIntValue()).append(' ');
		}
	}

	/** Level of one enchantment (by id path like "mending") on the item or stored in a book; 0 if absent. */
	public static int enchantLevel(ItemStack stack, boolean stored, String id) {
		ItemEnchantmentsComponent comp = stack.get(stored ? DataComponentTypes.STORED_ENCHANTMENTS : DataComponentTypes.ENCHANTMENTS);
		if (comp == null) return 0;
		for (var entry : comp.getEnchantmentEntries()) {
			String path = entry.getKey().getKey().map(k -> k.getValue().getPath()).orElse("?");
			if (path.equals(id)) return entry.getIntValue();
		}
		return 0;
	}

	public static int enchantCount(ItemStack stack, boolean stored) {
		ItemEnchantmentsComponent comp = stack.get(stored ? DataComponentTypes.STORED_ENCHANTMENTS : DataComponentTypes.ENCHANTMENTS);
		return comp == null ? 0 : comp.getEnchantmentEntries().size();
	}

	/** Slot id (in this handler) of the player inventory index 0..35, or -1. */
	public static int playerSlotId(ScreenHandler handler, int inventoryIndex) {
		for (Slot slot : handler.slots) {
			if (slot.inventory instanceof PlayerInventory && slot.getIndex() == inventoryIndex) return slot.id;
		}
		return -1;
	}

	public static String describe(ItemStack stack) {
		return describe(stack, lore(stack));
	}

	private static String describe(ItemStack stack, List<String> lore) {
		StringBuilder sb = new StringBuilder();
		sb.append(itemId(stack)).append(" x").append(stack.getCount());
		sb.append(" | name: ").append(stack.getName().getString());
		String ench = enchants(stack);
		if (!ench.isEmpty()) sb.append(" | enchants: ").append(ench);
		if (!lore.isEmpty()) sb.append(" | lore: ").append(String.join(" / ", lore));
		return sb.toString();
	}

	// ---------- clicking ----------

	/** Click only if the open menu has this syncId and the cursor is empty. Returns false if it did not click. */
	public static boolean click(MinecraftClient client, int syncId, int slotId, int button, SlotActionType type) {
		return click(client, syncId, slotId, button, type, false);
	}

	public static boolean click(MinecraftClient client, int syncId, int slotId, int button,
								SlotActionType type, boolean allowCursorItem) {
		HandledScreen<?> hs = screen(client);
		if (hs == null || client.player == null || client.interactionManager == null) return false;
		ScreenHandler handler = hs.getScreenHandler();
		if (handler != client.player.currentScreenHandler || handler.syncId != syncId) return false;
		if (slotId < 0 || slotId >= handler.slots.size()) return false;
		if (!allowCursorItem && !handler.getCursorStack().isEmpty()) return false;
		client.interactionManager.clickSlot(syncId, slotId, button, type, client.player);
		return true;
	}

	/** One line into config/donutauto-menus.txt (screen changes and chat while a dump is armed). */
	public static void note(String text) {
		try {
			Path file = FabricLoader.getInstance().getConfigDir().resolve("donutauto-menus.txt");
			Files.writeString(file, "[note " + java.time.LocalDateTime.now().withNano(0) + "] " + text + "\n",
				java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
		} catch (IOException ignored) {
			// notes are optional
		}
	}

	// ---------- dump ----------

	public static String dump(HandledScreen<?> hs, boolean settled) {
		ScreenHandler handler = hs.getScreenHandler();
		long container = handler.slots.stream().filter(Gui::isMenuSlot).count();

		StringBuilder sb = new StringBuilder();
		sb.append("title: ").append(hs.getTitle().getString()).append('\n');
		sb.append("screen class: ").append(hs.getClass().getName()).append('\n');
		sb.append("handler class: ").append(handler.getClass().getName()).append('\n');
		sb.append("syncId: ").append(handler.syncId).append('\n');
		sb.append("menu slots: ").append(container).append(", total slots: ").append(handler.slots.size()).append('\n');
		sb.append("snapshot: ").append(settled ? "settled" : "timed out; may be empty or incomplete").append('\n');
		sb.append("cursor occupied: ").append(!handler.getCursorStack().isEmpty()).append("\n\n");

		int priceSlots = 0;
		for (Slot slot : handler.slots) {
			if (!isMenuSlot(slot)) continue;
			ItemStack stack = slot.getStack();
			sb.append("MENU slot ").append(slot.id).append(": ");
			if (stack.isEmpty()) {
				sb.append("empty\n");
				continue;
			}
			List<String> lore = lore(stack);
			sb.append(describe(stack, lore)).append('\n');
			List<MarketPrices.Observation> prices = MarketPrices.read(lore);
			if (!prices.isEmpty()) priceSlots++;
			for (MarketPrices.Observation price : prices) {
				sb.append("    observed ").append(price.describe()).append('\n');
			}
		}
		sb.append("\nSlots with recognized price labels: ").append(priceSlots).append('\n');

		if (hs instanceof MerchantScreen ms) {
			sb.append("\ntrades:\n");
			sb.append(Trades.describeOffers(ms));
		}

		Path directory = FabricLoader.getInstance().getConfigDir();
		try {
			Files.createDirectories(directory);
			Path file = directory.resolve("donutauto-menus.txt");
			String block = "===== menu captured " + java.time.LocalDateTime.now().withNano(0) + " =====\n" + sb + "\n\n";
			Files.writeString(file, block, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
			return file.getFileName().toString();
		} catch (IOException e) {
			Alerts.notifyLocal("could not write the dump: " + e.getClass().getSimpleName());
			return null;
		}
	}
}
