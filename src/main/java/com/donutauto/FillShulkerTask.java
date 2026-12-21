package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/**
 * Opens the placed shulker box nearest to the player (within 4 blocks; the owner puts a coloured shulker in front of each villager)
 * and shift-clicks every enchanted book of the inventory into it, until the books are gone or the box is full (27 slots).
 * Run it right after buybooks at the same villager.
 */
public class FillShulkerTask implements Task {
	private enum S { OPEN, WAIT_OPEN, MOVE, WAIT_CLOSE }

	private final Guard guard = new Guard(200, 0);
	private S s = S.OPEN;
	private BlockPos box;
	private int tries;
	private int moved;
	private int cool;
	private int startBooks = -1;

	private final String color;

	public FillShulkerTask() {
		this("any");
	}

	public FillShulkerTask(String color) {
		this.color = color;
	}

	@Override
	public String name() {
		return "fill the nearest shulker box with enchanted books";
	}

	private boolean fail(MinecraftClient client, String why) {
		if (client.player != null && Gui.screen(client) != null) client.player.closeHandledScreen();
		DonutAutoClient.TASKS.stop(client, name() + ": " + why);
		return false;
	}

	private static int books(ClientPlayerEntity p) {
		return Inv.count(p, Items.ENCHANTED_BOOK);
	}

	private BlockPos findBox(MinecraftClient client, ClientPlayerEntity p) {
		BlockPos base = p.getBlockPos();
		BlockPos best = null;
		double bestD = Double.MAX_VALUE;
		for (int dx = -4; dx <= 4; dx++) {
			for (int dy = -3; dy <= 3; dy++) {
				for (int dz = -4; dz <= 4; dz++) {
					BlockPos pos = base.add(dx, dy, dz);
					if (!ShulkerTask.matches(color, client.world.getBlockState(pos).getBlock())) continue;
					double d = p.getEyePos().squaredDistanceTo(Vec3d.ofCenter(pos));
					if (d <= 20.0 && d < bestD) {
						bestD = d;
						best = pos;
					}
				}
			}
		}
		return best;
	}

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null) return fail(client, "no world");
		if (startBooks < 0) {
			startBooks = books(p);
			if (startBooks == 0) {
				Alerts.notifyUser(name() + ": no enchanted books in the inventory");
				return true;
			}
		}
		if (guard.timedOut()) return fail(client, "timeout (" + s + ")");

		switch (s) {
			case OPEN -> {
				if (Gui.screen(client) != null) {
					p.closeHandledScreen();
					return false;
				}
				box = findBox(client, p);
				if (box == null) return fail(client, "no " + color + " shulker box within 4 blocks");
				Aim.at(p, Vec3d.ofCenter(box));
				Vec3d face = Vec3d.ofCenter(box).add(0, 0.5, 0);
				client.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(face, Direction.UP, box, false));
				p.swingHand(Hand.MAIN_HAND);
				guard.reset();
				s = S.WAIT_OPEN;
			}
			case WAIT_OPEN -> {
				if (p.currentScreenHandler instanceof ShulkerBoxScreenHandler && Gui.screen(client) != null) {
					cool = 6;
					s = S.MOVE;
				}
			}
			case MOVE -> {
				HandledScreen<?> hs = Gui.screen(client);
				if (hs == null || !(p.currentScreenHandler instanceof ShulkerBoxScreenHandler)) {
					if (++tries > 2) return fail(client, "the shulker box closed by itself (something above it?)");
					s = S.OPEN;
					return false;
				}
				if (--cool > 0) return false;
				ScreenHandler h = hs.getScreenHandler();
				for (Slot slot : h.slots) {
					if (slot.inventory != p.getInventory()) continue;
					ItemStack st = slot.getStack();
					if (!st.isOf(Items.ENCHANTED_BOOK)) continue;
					int before = emptyBoxSlots(h);
					if (before == 0) return finish(client, p, "the shulker box is full");
					if (!Gui.click(client, h.syncId, slot.id, 0, SlotActionType.QUICK_MOVE)) return false;
					moved++;
					cool = 3;
					DonutAutoClient.TASKS.markProgress();
					return false;
				}
				return finish(client, p, "all books moved");
			}
			case WAIT_CLOSE -> {
				if (Gui.screen(client) == null) {
					int left = books(p);
					Alerts.notifyUser(name() + ": moved " + (startBooks - left) + " books, " + left + " left in the inventory");
					return true;
				}
			}
		}
		return false;
	}

	private static int emptyBoxSlots(ScreenHandler h) {
		int n = 0;
		for (int i = 0; i < 27; i++) if (h.getSlot(i).getStack().isEmpty()) n++;
		return n;
	}

	private boolean finish(MinecraftClient client, ClientPlayerEntity p, String why) {
		Alerts.info(name() + ": " + why);
		p.closeHandledScreen();
		guard.reset();
		s = S.WAIT_CLOSE;
		return false;
	}
}
