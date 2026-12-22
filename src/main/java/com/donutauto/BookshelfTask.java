package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/**
 * Turns bookshelves from the inventory into empty books: place one on the floor in front of the player,
 * break it with an axe (an axe, not silk touch, so it drops 3 books), repeat. Stand on solid ground with one free
 * block in front of you. Needs an axe and bookshelves in the inventory (buy them with buystack bookshelf bookshelf 1 3m).
 */
public class BookshelfTask implements Task {
	private enum S { PICK_SHELF, WAIT_SHELF, PLACE, WAIT_PLACED, PICK_AXE, WAIT_AXE, BREAK, WAIT_DROP, RETURN }

	private final int count;
	private final Guard guard = new Guard(600, 0);
	private S s = S.PICK_SHELF;
	private BlockPos target;
	private Direction face;
	private int done;
	private int wait;
	private int booksBefore;
	private int shelvesBefore;
	private boolean started;
	private final Walker walker = new Walker();
	private boolean walking;
	private S lastLogged;
	private Vec3d startPos;

	/** After 10 ticks without books, walk onto the spot where the drop landed. */
	private boolean walkDrop() {
		if (!walking) {
			walking = true;
			walker.start(Vec3d.ofCenter(target), 0.6, 100);
		}
		return true;
	}

	public BookshelfTask(int count) {
		this.count = count;
	}

	private boolean shelfAlready;

	/** Picks a free floor block 1.5 blocks away on one of the four sides (the way you face first), or a side that already holds a bookshelf. */
	private boolean pickTarget(MinecraftClient client, ClientPlayerEntity p) {
		Direction f = p.getHorizontalFacing();
		Direction[] order = {f, f.rotateYClockwise(), f.rotateYCounterclockwise(), f.getOpposite()};
		shelfAlready = false;
		for (Direction d : order) {
			BlockPos t = BlockPos.ofFloored(p.getX() + d.getOffsetX() * 1.5, p.getY(), p.getZ() + d.getOffsetZ() * 1.5);
			boolean shelf = client.world.getBlockState(t).isOf(net.minecraft.block.Blocks.BOOKSHELF);
			boolean free = client.world.getBlockState(t).isAir() && !client.world.getBlockState(t.down()).isAir();
			if (shelf || free) {
				target = t;
				face = d;
				shelfAlready = shelf;
				return true;
			}
		}
		return false;
	}

	@Override
	public String name() {
		return "bookshelves to books";
	}

	private boolean fail(MinecraftClient client, String why) {
		client.options.attackKey.setPressed(false);
		DonutAutoClient.TASKS.stop(client, name() + ": " + why);
		return false;
	}

	private static boolean isAxe(ItemStack st) {
		return st.isIn(ItemTags.AXES);
	}

	/** Puts the first matching inventory stack into the hand. Returns false when there is none. */
	private static boolean hold(MinecraftClient client, ClientPlayerEntity p, java.util.function.Predicate<ItemStack> test) {
		int idx = Inv.firstSlot(p, test);
		if (idx < 0) return false;
		int hand = p.getInventory().selectedSlot;
		if (idx < 9) p.getInventory().selectedSlot = idx;
		else client.interactionManager.clickSlot(0, idx, hand, SlotActionType.SWAP, p);
		return true;
	}

	@Override
	public void onStop(MinecraftClient client) {
		client.options.attackKey.setPressed(false);
		walker.release(client);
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
		if (!started) {
			started = true;
			startPos = p.getPos();
			if (Inv.firstSlot(p, BookshelfTask::isAxe) < 0) return fail(client, "no axe in the inventory");
			if (!pickTarget(client, p)) return fail(client, "no free floor block on any side of you (move to open ground)");
			if (shelfAlready) s = S.PICK_AXE; // a bookshelf is already standing there: just break it
		}
		Aim.at(p, Vec3d.ofCenter(target));
		if (s != lastLogged) {
			lastLogged = s;
			Alerts.info(name() + ": " + s + " target " + target.toShortString() + " block " + client.world.getBlockState(target).getBlock().getName().getString()
				+ " pos " + (int) p.getX() + " " + (int) p.getY() + " " + (int) p.getZ());
		}

		switch (s) {
			case PICK_SHELF -> {
				if (done >= count) {
					Alerts.notifyUser(name() + ": done, " + done + " bookshelves broken");
					return true;
				}
				if (!hold(client, p, st -> st.isOf(Items.BOOKSHELF))) {
					Alerts.notifyUser(name() + ": no more bookshelves, " + done + " broken");
					return true;
				}
				if (!pickTarget(client, p)) return fail(client, "no free floor block on any side of you (move to open ground)");
				wait = 0;
				s = shelfAlready ? S.PICK_AXE : S.WAIT_SHELF;
			}
			case WAIT_SHELF -> {
				if (++wait < 6) return false;
				if (!p.getMainHandStack().isOf(Items.BOOKSHELF)) return fail(client, "could not hold a bookshelf");
				s = S.PLACE;
			}
			case PLACE -> {
				BlockPos below = target.down();
				Vec3d hit = Vec3d.ofCenter(below).add(0, 0.5, 0);
				client.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, below, false));
				p.swingHand(Hand.MAIN_HAND);
				wait = 0;
				s = S.WAIT_PLACED;
			}
			case WAIT_PLACED -> {
				if (client.world.getBlockState(target).isOf(net.minecraft.block.Blocks.BOOKSHELF)) {
					s = S.PICK_AXE;
				} else if (++wait > 30) {
					return fail(client, "the bookshelf was not placed");
				}
			}
			case PICK_AXE -> {
				if (!hold(client, p, BookshelfTask::isAxe)) return fail(client, "no axe in the inventory");
				wait = 0;
				s = S.WAIT_AXE;
			}
			case WAIT_AXE -> {
				if (++wait < 6) return false;
				if (!isAxe(p.getMainHandStack())) return fail(client, "could not hold the axe");
				booksBefore = Inv.count(p, Items.BOOK);
				shelvesBefore = Inv.count(p, Items.BOOKSHELF);
				wait = 0;
				s = S.BREAK;
			}
			case BREAK -> {
				if (client.world.getBlockState(target).isAir()) {
					client.options.attackKey.setPressed(false);
					wait = 0;
					s = S.WAIT_DROP;
					return false;
				}
				// hold the real attack key, exactly like a player does
				client.options.attackKey.setPressed(true);
				if (++wait == 10 && !(client.crosshairTarget instanceof BlockHitResult bhr && bhr.getBlockPos().equals(target))) {
					return fail(client, "the crosshair is not on the bookshelf, so the break cannot start");
				}
				if (wait > 300) return fail(client, "the bookshelf did not break");
			}
			case RETURN -> {
				Walker.Result rr = walker.tick(client);
				if (rr == Walker.Result.RUNNING) return false;
				walker.release(client);
				s = S.PICK_SHELF;
			}
			case WAIT_DROP -> {
				if (Inv.count(p, Items.BOOK) > booksBefore) {
					done++;
					DonutAutoClient.TASKS.markProgress();
					guard.reset();
					if (walking) {
						walking = false;
						walker.release(client);
						s = S.PICK_SHELF;
					} else {
						s = S.PICK_SHELF;
					}
				} else if (Inv.count(p, Items.BOOKSHELF) > shelvesBefore) {
					return fail(client, "the bookshelf dropped itself: this axe has Silk Touch. Use an axe without it");
				} else if (wait >= 10 && walkDrop()) {
					Walker.Result wr = walker.tick(client);
					wait++;
				} else if (++wait > 120) {
					return fail(client, "no books arrived (inventory full, the server cancelled the break, or the drop landed out of reach)");
				}
			}
		}
		return false;
	}
}
