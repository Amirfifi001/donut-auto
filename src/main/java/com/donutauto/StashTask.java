package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/**
 * The stash chest (saved once with /donutauto stash set while looking at it).
 * PUT: moves everything of an item into the chest except `amount` kept in the inventory (whole stacks only).
 * TAKE: moves stacks of an item out of the chest until the inventory holds at least `amount` (whole stacks, may overshoot a little).
 */
public class StashTask implements Task {
	public enum Mode { PUT, TAKE }

	private enum S { START, WALK, OPEN, WAIT_OPEN, MOVE, WAIT_CLOSE }

	private final Mode mode;
	private final Item item;
	private final int amount;
	private final Guard guard = new Guard(90, 0);
	private final Walker walker = new Walker();
	private S s = S.START;
	private BlockPos chest;
	private int cool;
	private int tries;
	private int moved;
	private int have = -1;

	public StashTask(Mode mode, Item item, int amount) {
		this.mode = mode;
		this.item = item;
		this.amount = amount;
	}

	public static Item parseItem(String id) {
		Identifier ident = Identifier.tryParse(id.contains(":") ? id : "minecraft:" + id);
		if (ident == null || !Registries.ITEM.containsId(ident)) return null;
		return Registries.ITEM.get(ident);
	}

	@Override
	public String name() {
		return "stash " + mode.name().toLowerCase() + " " + Registries.ITEM.getId(item).getPath();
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

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null) return fail(client, "no world");
		if (guard.timedOut()) return fail(client, "timeout (" + s + ")");

		switch (s) {
			case START -> {
				Config.Loc c = Config.get().stashChest;
				if (c == null) return fail(client, "no stash chest saved: look at the chest and use /donutauto stash set");
				if (!client.world.getRegistryKey().getValue().toString().equals(c.dim)) return fail(client, "the stash chest is in another dimension");
				chest = BlockPos.ofFloored(c.x, c.y, c.z);
				if (p.getEyePos().squaredDistanceTo(Vec3d.ofCenter(chest)) > 16.0) {
					walker.start(Vec3d.ofCenter(chest), 2.5, 600);
					s = S.WALK;
				} else {
					s = S.OPEN;
				}
			}
			case WALK -> {
				Walker.Result r = walker.tick(client);
				if (r == Walker.Result.FAILED) return fail(client, "could not walk to the chest: " + walker.failReason());
				if (r == Walker.Result.ARRIVED) s = S.OPEN;
			}
			case OPEN -> {
				if (Gui.screen(client) != null) {
					p.closeHandledScreen();
					return false;
				}
				Aim.at(p, Vec3d.ofCenter(chest));
				client.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(Vec3d.ofCenter(chest).add(0, 0.5, 0), Direction.UP, chest, false));
				p.swingHand(Hand.MAIN_HAND);
				guard.reset();
				s = S.WAIT_OPEN;
			}
			case WAIT_OPEN -> {
				if (p.currentScreenHandler instanceof GenericContainerScreenHandler && Gui.screen(client) != null) {
					cool = 6;
					s = S.MOVE;
				}
			}
			case MOVE -> {
				HandledScreen<?> hs = Gui.screen(client);
				if (hs == null || !(p.currentScreenHandler instanceof GenericContainerScreenHandler)) {
					if (++tries > 2) return fail(client, "the chest closed by itself (something above it?)");
					s = S.OPEN;
					return false;
				}
				if (--cool > 0) return false;
				ScreenHandler h = hs.getScreenHandler();
				if (have < 0) have = Inv.count(p, item);
				for (Slot slot : h.slots) {
					boolean inPlayer = slot.inventory == p.getInventory();
					ItemStack st = slot.getStack();
					if (!st.isOf(item)) continue;
					if (mode == Mode.PUT) {
						if (!inPlayer) continue;
						int excess = have - amount;
						if (excess < st.getCount()) continue; // keep the rest, whole stacks only
						if (!Gui.click(client, h.syncId, slot.id, 0, SlotActionType.QUICK_MOVE)) return false;
						have -= st.getCount();
						moved += st.getCount();
					} else {
						if (inPlayer) continue;
						if (have >= amount) break;
						if (!Gui.click(client, h.syncId, slot.id, 0, SlotActionType.QUICK_MOVE)) return false;
						have += st.getCount();
						moved += st.getCount();
					}
					cool = 3;
					DonutAutoClient.TASKS.markProgress();
					return false;
				}
				Alerts.notifyUser(name() + ": moved " + moved);
				p.closeHandledScreen();
				guard.reset();
				s = S.WAIT_CLOSE;
			}
			case WAIT_CLOSE -> {
				if (Gui.screen(client) == null) return true;
			}
		}
		return false;
	}
}
