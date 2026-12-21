package com.donutauto;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/**
 * Fills the saved anvil spots (/donutauto anvilspot add) with anvils from the inventory.
 * Anvils break when used, so run this before the anvil work: every spot that is not an anvil gets one.
 * Stops with a clear message when the inventory has no anvil left ("need N more anvils").
 * Stand near the spots first (a spot must be within 4.5 blocks).
 */
public class AnvilPlaceTask implements Task {
	private enum S { PICK, WAIT_HAND, WAIT_PLACED }

	private final List<BlockPos> missing = new ArrayList<>();
	private S s = S.PICK;
	private boolean scanned;
	private BlockPos current;
	private int wait;
	private int tries;
	private int placed;
	private boolean walked;
	private WalkTask walk;
	private int skipped;

	@Override
	public String name() {
		return "place anvils";
	}

	private boolean fail(MinecraftClient client, String why) {
		DonutAutoClient.TASKS.stop(client, name() + ": " + why);
		return false;
	}

	static boolean isAnvilItem(ItemStack st) {
		return st.isOf(Items.ANVIL) || st.isOf(Items.CHIPPED_ANVIL) || st.isOf(Items.DAMAGED_ANVIL);
	}

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null) return fail(client, "no world");
		if (Gui.screen(client) != null) {
			p.closeHandledScreen();
			return false;
		}
		// stand position: if "anvilstand" is saved (/donutauto loc set anvilstand), go there first
		Config.Loc stand = Config.get().locations.get("anvilstand");
		if (stand != null && !walked) {
			if (p.getPos().squaredDistanceTo(stand.x, stand.y, stand.z) > 2.25 && p.getWorld().getRegistryKey().getValue().toString().equals(stand.dim)) {
				if (walk == null) walk = new WalkTask("anvilstand");
				if (!walk.tick(client)) return false;
			}
			walked = true;
		}
		if (!scanned) {
			scanned = true;
			Config cfg = Config.get();
			String dim = client.world.getRegistryKey().getValue().toString();
			if (cfg.anvilSpots.isEmpty()) return fail(client, "no anvil spots saved (look at a spot and run /donutauto anvilspot add)");
			for (Config.Loc l : cfg.anvilSpots) {
				if (!l.dim.equals(dim)) continue;
				BlockPos pos = BlockPos.ofFloored(l.x, l.y, l.z);
				if (!client.world.getBlockState(pos).isIn(BlockTags.ANVIL)) missing.add(pos);
			}
			if (missing.isEmpty()) {
				Alerts.notifyUser(name() + ": all anvil spots are filled");
				return true;
			}
			// stacked anvils: always fill the lowest spot first, so the one above has something to sit on
			missing.sort(java.util.Comparator.comparingInt(BlockPos::getY));
		}

		switch (s) {
			case PICK -> {
				if (missing.isEmpty()) {
					Alerts.notifyUser(name() + ": done, placed " + placed + (skipped > 0 ? ", " + skipped + " spots out of reach (stand closer and run again)" : ""));
					return true;
				}
				current = missing.get(0);
				int idx = Inv.firstSlot(p, AnvilPlaceTask::isAnvilItem);
				if (idx < 0) return fail(client, "no anvil in the inventory, " + missing.size() + " more needed (buy a stack on the AH)");
				if (!client.world.getBlockState(current).isAir() && !client.world.getBlockState(current).isReplaceable()) {
					return fail(client, "spot " + current.toShortString() + " is occupied by something else");
				}
				if (client.world.getBlockState(current.down()).isAir()) {
					return fail(client, "nothing under spot " + current.toShortString() + " to place the anvil on");
				}
				if (p.getEyePos().distanceTo(Vec3d.ofCenter(current)) > 4.5) {
					skipped++;
					missing.remove(0);
					return false;
				}
				int hand = p.getInventory().selectedSlot;
				if (idx < 9) p.getInventory().selectedSlot = idx;
				else client.interactionManager.clickSlot(0, idx, hand, SlotActionType.SWAP, p);
				wait = 0;
				s = S.WAIT_HAND;
			}
			case WAIT_HAND -> {
				if (++wait < 6) return false;
				if (!isAnvilItem(p.getMainHandStack())) return fail(client, "could not get an anvil into the hand");
				BlockPos below = current.down();
				Aim.at(p, Vec3d.ofCenter(below).add(0, 0.5, 0));
				Vec3d hit = Vec3d.ofCenter(below).add(0, 0.5, 0);
				client.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, below, false));
				p.swingHand(Hand.MAIN_HAND);
				wait = 0;
				s = S.WAIT_PLACED;
			}
			case WAIT_PLACED -> {
				BlockState st = client.world.getBlockState(current);
				if (st.isIn(BlockTags.ANVIL)) {
					placed++;
					missing.remove(0);
					tries = 0;
					DonutAutoClient.TASKS.markProgress();
					wait = 0;
					s = S.PICK;
				} else if (++wait > 40) {
					if (++tries > 2) return fail(client, "the anvil was not placed at " + current.toShortString());
					wait = 0;
					s = S.PICK;
				}
			}
		}
		return false;
	}
}
