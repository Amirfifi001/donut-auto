package com.donutauto;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.screen.AnvilScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/**
 * Puts the books of the configured recipe on armor pieces of one kind (helmet, chestplate, leggings, boots)
 * that are loose in the inventory, in the order AnvilPlanner found. Uses an anvil block within 4 blocks.
 * Each step is checked: the server's level cost must not be above the model's, and the new piece must really appear.
 */
public class AnvilTask implements Task {
	private enum S { PICK, OPEN, WAIT_MENU, LOAD_ARMOR, LOAD_BOOK, WAIT_OUTPUT, WAIT_INV }

	private final String kind;
	private final int target;
	private final Guard guard = new Guard(60, 0);

	private List<AnvilPlanner.Enchant> order;
	private List<Integer> costs;
	private S s = S.PICK;
	private int step;
	private int done;
	private int phase;
	private int wait;
	private int tries;
	private BlockPos anvil;
	private Task refill;
	private int refills;

	public AnvilTask(String kind, int target) {
		this.kind = kind;
		this.target = target;
	}

	@Override
	public String name() {
		return "anvil " + kind + " x" + target;
	}

	@Override
	public boolean ownsScreens() {
		return true;
	}

	private void enter(S next) {
		s = next;
		phase = 0;
		wait = 0;
		guard.reset();
	}

	private boolean fail(MinecraftClient client, String why) {
		close(client);
		DonutAutoClient.TASKS.stop(client, name() + ": " + why);
		return false;
	}

	private static void close(MinecraftClient client) {
		if (client.player != null && Gui.screen(client) != null) client.player.closeHandledScreen();
	}

	private boolean reopen(MinecraftClient client, String why) {
		if (++tries > 3) return fail(client, why);
		Alerts.info(name() + ": " + why + ", opening the anvil again (" + tries + ")");
		close(client);
		enter(S.PICK);
		return false;
	}

	private AnvilScreenHandler handler(MinecraftClient client, ClientPlayerEntity p) {
		if (Gui.screen(client) != null && p.currentScreenHandler instanceof AnvilScreenHandler h
			&& h == Gui.screen(client).getScreenHandler() && h.syncId != 0) return h;
		return null;
	}

	private boolean isKind(ItemStack stack) {
		if (stack.isEmpty()) return false;
		return Gui.itemId(stack).endsWith("_" + kind);
	}

	/** The piece being worked on: right kind, exactly the first `applied` enchantments of the plan. */
	private int findPiece(ClientPlayerEntity p, int applied) {
		for (int i = 0; i < 36; i++) {
			ItemStack stack = p.getInventory().getStack(i);
			if (!isKind(stack) || Gui.enchantCount(stack, false) != applied) continue;
			boolean ok = true;
			for (int k = 0; k < applied && ok; k++) {
				ok = Gui.enchantLevel(stack, false, order.get(k).id()) == order.get(k).level();
			}
			if (ok) return i;
		}
		return -1;
	}

	private int findBook(ClientPlayerEntity p, AnvilPlanner.Enchant e) {
		for (int i = 0; i < 36; i++) {
			ItemStack stack = p.getInventory().getStack(i);
			if (stack.isOf(Items.ENCHANTED_BOOK) && Gui.enchantCount(stack, true) == 1
				&& Gui.enchantLevel(stack, true, e.id()) == e.level()) return i;
		}
		return -1;
	}

	private boolean buildPlan(MinecraftClient client) {
		Config cfg = Config.get();
		List<String> specs = cfg.recipe.get(kind);
		if (specs == null || specs.isEmpty()) return false;
		List<AnvilPlanner.Enchant> books = new ArrayList<>();
		for (String spec : specs) {
			AnvilPlanner.Enchant e = AnvilPlanner.parse(spec);
			if (e == null || !AnvilPlanner.canApplyTo(kind, e)) return false;
			books.add(e);
		}
		try {
			AnvilPlanner.Plan plan = AnvilPlanner.best(books);
			if (!plan.possible()) return false;
			order = plan.order();
			costs = plan.stepCosts();
			return true;
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null) return fail(client, "no world");
		if (order == null && !buildPlan(client)) return fail(client, "the recipe for " + kind + " is missing, invalid or too expensive");
		if (done >= target) {
			close(client);
			Alerts.notifyUser(name() + ": done");
			return true;
		}

		switch (s) {
			case PICK -> {
				if (findPiece(p, step) < 0) {
					close(client);
					if (step == 0) {
						Alerts.notifyUser(name() + ": no more plain " + kind + " in the inventory, finished " + done);
						return true;
					}
					return fail(client, "the piece in progress is missing from the inventory");
				}
				if (findBook(p, order.get(step)) < 0) return fail(client, "no book " + order.get(step) + " in the inventory");
				enter(handler(client, p) != null ? S.LOAD_ARMOR : S.OPEN);
			}
			case OPEN -> {
				if (anvil == null || !client.world.getBlockState(anvil).isIn(BlockTags.ANVIL)) {
					anvil = null;
					double best = Double.MAX_VALUE;
					BlockPos base = p.getBlockPos();
					for (int dx = -4; dx <= 4; dx++) {
						for (int dy = -3; dy <= 3; dy++) {
							for (int dz = -4; dz <= 4; dz++) {
								BlockPos pos = base.add(dx, dy, dz);
								BlockState state = client.world.getBlockState(pos);
								if (!state.isIn(BlockTags.ANVIL)) continue;
								double d = p.getEyePos().squaredDistanceTo(Vec3d.ofCenter(pos));
								if (d < best) {
									best = d;
									anvil = pos;
								}
							}
						}
					}
					if (anvil == null) {
						// every anvil is gone: refill the saved spots (bottom floor first); buy a stack on the AH if none is left
						if (Config.get().anvilSpots.isEmpty()) return fail(client, "no anvil within 4 blocks (and no saved anvil spots to refill)");
						if (refill == null) {
							refill = Inv.firstSlot(p, AnvilPlaceTask::isAnvilItem) >= 0 ? new AnvilPlaceTask() : new BuyAnvilTask(1);
							Alerts.notifyUser(name() + ": no anvil left, " + (refill instanceof BuyAnvilTask ? "buying a stack" : "placing anvils"));
						}
						if (refill.tick(client)) {
							refill = refill instanceof BuyAnvilTask ? new AnvilPlaceTask() : null;
							if (refill == null) {
								anvil = null;
								if (++refills > 3) return fail(client, "refilled 3 times and still no anvil nearby");
							}
						}
						guard.reset();
						return false;
					}
				}
				Vec3d face = Vec3d.ofCenter(anvil).add(0, 0.5, 0);
				if (p.getEyePos().squaredDistanceTo(face) > 20.0) return fail(client, "the anvil is too far");
				Aim.at(p, Vec3d.ofCenter(anvil));
				if (++wait < 3) return false;
				client.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(face, Direction.UP, anvil, false));
				enter(S.WAIT_MENU);
			}
			case WAIT_MENU -> {
				if (handler(client, p) != null) enter(S.LOAD_ARMOR);
				else if (guard.timedOut()) return reopen(client, "the anvil did not open");
			}
			case LOAD_ARMOR, LOAD_BOOK -> {
				AnvilScreenHandler h = handler(client, p);
				if (h == null) return reopen(client, "the anvil closed");
				boolean armor = s == S.LOAD_ARMOR;
				int slot = armor ? 0 : 1;
				if (phase == 0) {
					if (!h.getSlot(slot).getStack().isEmpty()) return fail(client, "anvil slot " + slot + " is not empty");
					int inv = armor ? findPiece(p, step) : findBook(p, order.get(step));
					int id = inv < 0 ? -1 : Gui.playerSlotId(h, inv);
					if (id < 0) return fail(client, "could not find the item to load");
					if (!Gui.click(client, h.syncId, id, 0, SlotActionType.PICKUP)) return fail(client, "the click was refused");
					phase = 1;
				} else {
					ItemStack cursor = h.getCursorStack();
					if (cursor.isEmpty()) return fail(client, "nothing on the cursor");
					if (armor ? !isKind(cursor) : !cursor.isOf(Items.ENCHANTED_BOOK)) return fail(client, "wrong item on the cursor");
					if (!Gui.click(client, h.syncId, slot, 0, SlotActionType.PICKUP, true)) return fail(client, "the click was refused");
					enter(armor ? S.LOAD_BOOK : S.WAIT_OUTPUT);
				}
			}
			case WAIT_OUTPUT -> {
				AnvilScreenHandler h = handler(client, p);
				if (h == null) return reopen(client, "the anvil closed");
				ItemStack out = h.getSlot(2).getStack();
				if (!out.isEmpty()) {
					int cost = h.getLevelCost();
					AnvilPlanner.Enchant e = order.get(step);
					if (cost >= AnvilPlanner.TOO_EXPENSIVE) return fail(client, "too expensive: " + cost + " levels");
					if (cost > costs.get(step)) return fail(client, "server cost " + cost + " is above the model's " + costs.get(step) + "; check the multipliers");
					if (cost > p.experienceLevel) return fail(client, "need " + cost + " levels, have " + p.experienceLevel);
					if (!isKind(out) || Gui.enchantLevel(out, false, e.id()) != e.level()) return fail(client, "unexpected anvil output: " + Gui.describe(out));
					if (!Gui.click(client, h.syncId, 2, 0, SlotActionType.QUICK_MOVE)) return fail(client, "the click was refused");
					enter(S.WAIT_INV);
				} else if (guard.timedOut()) {
					return fail(client, "the anvil gave no output (wrong item or conflict?)");
				}
			}
			case WAIT_INV -> {
				if (findPiece(p, step + 1) >= 0) {
					DonutAutoClient.TASKS.markProgress();
					tries = 0;
					if (++step >= order.size()) {
						step = 0;
						done++;
					}
					enter(S.PICK);
				} else if (guard.timedOut()) {
					return fail(client, "the enchanted piece did not reach the inventory");
				}
			}
		}
		return false;
	}

	@Override
	public void onPause(MinecraftClient client) {
		close(client);
		enter(S.PICK);
	}

	@Override
	public void onStop(MinecraftClient client) {
		close(client);
	}
}
