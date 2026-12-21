package com.donutauto;

import net.minecraft.block.BlockState;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.DyeColor;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.Locale;

/**
 * placeshulker <color>: make sure a shulker box of that colour stands within reach. If one already stands nearby it
 * walks closer (and does nothing else); otherwise it puts one from the inventory on a free floor block next to the player.
 * pickshulker <color>: breaks the nearest placed box of that colour with a pickaxe and picks it up (contents stay inside).
 * Colours: yellow, pink, red, white ... any dye name, "plain" for the undyed box, "any" for every box.
 */
public class ShulkerTask implements Task {
	public enum Mode { PLACE, PICK }

	private enum S { START, WALK, HOLD, WAIT_HOLD, PLACE, WAIT_PLACED, BREAK, WAIT_DROP }

	private final Mode mode;
	private final String color;
	private final Guard guard = new Guard(120, 0);
	private final Walker walker = new Walker();
	private S s = S.START;
	private BlockPos target;
	private int wait;
	private int before;

	public ShulkerTask(Mode mode, String color) {
		this.mode = mode;
		this.color = color.toLowerCase(Locale.ROOT);
	}

	/** @return null when the colour name is not valid */
	public static boolean validColor(String c) {
		c = c.toLowerCase(Locale.ROOT);
		return c.equals("any") || c.equals("plain") || DyeColor.byName(c, null) != null;
	}

	public static boolean matches(String color, net.minecraft.block.Block b) {
		if (!(b instanceof ShulkerBoxBlock sb)) return false;
		if (color.equals("any")) return true;
		DyeColor dc = sb.getColor();
		return color.equals("plain") ? dc == null : dc != null && dc.getName().equals(color);
	}

	@Override
	public String name() {
		return mode.name().toLowerCase(Locale.ROOT) + " shulker " + color;
	}

	@Override
	public void onStop(MinecraftClient client) {
		client.options.attackKey.setPressed(false);
	}

	private boolean fail(MinecraftClient client, String why) {
		client.options.attackKey.setPressed(false);
		DonutAutoClient.TASKS.stop(client, name() + ": " + why);
		return false;
	}

	private boolean isItem(ItemStack st) {
		return st.getItem() instanceof BlockItem bi && matches(color, bi.getBlock());
	}

	private BlockPos findBox(MinecraftClient client, ClientPlayerEntity p, int r) {
		BlockPos base = p.getBlockPos();
		BlockPos best = null;
		double bestD = Double.MAX_VALUE;
		for (int dx = -r; dx <= r; dx++) {
			for (int dy = -3; dy <= 3; dy++) {
				for (int dz = -r; dz <= r; dz++) {
					BlockPos pos = base.add(dx, dy, dz);
					if (!matches(color, client.world.getBlockState(pos).getBlock())) continue;
					double d = p.getEyePos().squaredDistanceTo(Vec3d.ofCenter(pos));
					if (d < bestD) {
						bestD = d;
						best = pos;
					}
				}
			}
		}
		return best;
	}

	private boolean hold(MinecraftClient client, ClientPlayerEntity p, java.util.function.Predicate<ItemStack> test) {
		int idx = Inv.firstSlot(p, test);
		if (idx < 0) return false;
		if (idx < 9) p.getInventory().selectedSlot = idx;
		else client.interactionManager.clickSlot(0, idx, p.getInventory().selectedSlot, SlotActionType.SWAP, p);
		return true;
	}

	private int boxItems(ClientPlayerEntity p) {
		int n = 0;
		for (int i = 0; i < p.getInventory().size(); i++) if (isItem(p.getInventory().getStack(i))) n += p.getInventory().getStack(i).getCount();
		return n;
	}

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null) return fail(client, "no world");
		if (Gui.screen(client) != null) {
			p.closeHandledScreen();
			return false;
		}
		if (guard.timedOut()) return fail(client, "timeout (" + s + ")");

		switch (s) {
			case START -> {
				BlockPos box = findBox(client, p, 10);
				if (mode == Mode.PICK) {
					if (box == null) {
						Alerts.notifyUser(name() + ": no box nearby, nothing to pick up");
						return true;
					}
					target = box;
					before = boxItems(p);
					s = S.HOLD;
					return false;
				}
				if (box != null) {
					double d = p.getEyePos().squaredDistanceTo(Vec3d.ofCenter(box));
					if (d <= 16.0) return true; // already within reach
					walker.start(Vec3d.ofCenter(box), 2.5, 400);
					s = S.WALK;
					return false;
				}
				// none standing: put one on a free floor block next to the player
				BlockPos feet = p.getBlockPos();
				for (Direction dir : Direction.Type.HORIZONTAL) {
					BlockPos t = BlockPos.ofFloored(p.getX() + dir.getOffsetX() * 1.5, p.getY(), p.getZ() + dir.getOffsetZ() * 1.5);
					if (client.world.getBlockState(t).isAir() && client.world.getBlockState(t.up()).isAir()
						&& client.world.getBlockState(t.down()).isSolidBlock(client.world, t.down())) {
						target = t;
						break;
					}
				}
				if (target == null) return fail(client, "no free floor block next to you for a shulker box");
				if (Inv.firstSlot(p, this::isItem) < 0) return fail(client, "no " + color + " shulker box in the inventory");
				s = S.HOLD;
			}
			case WALK -> {
				Walker.Result r = walker.tick(client);
				if (r == Walker.Result.FAILED) return fail(client, "could not walk to the box: " + walker.failReason());
				if (r == Walker.Result.ARRIVED) return true;
			}
			case HOLD -> {
				boolean ok = mode == Mode.PLACE ? hold(client, p, this::isItem) : hold(client, p, st -> st.isIn(ItemTags.PICKAXES));
				if (!ok) return fail(client, mode == Mode.PLACE ? "no " + color + " shulker box in the inventory" : "no pickaxe in the inventory");
				wait = 0;
				s = S.WAIT_HOLD;
			}
			case WAIT_HOLD -> {
				if (++wait < 6) return false;
				s = mode == Mode.PLACE ? S.PLACE : S.BREAK;
				wait = 0;
			}
			case PLACE -> {
				BlockPos below = target.down();
				Vec3d hit = Vec3d.ofCenter(below).add(0, 0.5, 0);
				Aim.at(p, hit);
				client.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, below, false));
				p.swingHand(Hand.MAIN_HAND);
				wait = 0;
				s = S.WAIT_PLACED;
			}
			case WAIT_PLACED -> {
				if (matches(color, client.world.getBlockState(target).getBlock())) return true;
				if (++wait > 30) return fail(client, "the shulker box was not placed");
			}
			case BREAK -> {
				BlockState st = client.world.getBlockState(target);
				Aim.at(p, Vec3d.ofCenter(target));
				if (st.isAir()) {
					client.options.attackKey.setPressed(false);
					wait = 0;
					s = S.WAIT_DROP;
					return false;
				}
				client.options.attackKey.setPressed(true);
				if (++wait == 10 && !(client.crosshairTarget instanceof BlockHitResult bhr && bhr.getBlockPos().equals(target))) {
					return fail(client, "the crosshair is not on the box, so the break cannot start");
				}
				if (wait > 300) return fail(client, "the box did not break");
			}
			case WAIT_DROP -> {
				if (boxItems(p) > before) return true;
				if (++wait > 60) return fail(client, "the box was not picked up (inventory full?)");
			}
		}
		return false;
	}
}
