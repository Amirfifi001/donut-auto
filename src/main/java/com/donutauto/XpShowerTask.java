package com.donutauto;

import net.minecraft.block.BlockState;
import net.minecraft.block.LeverBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/**
 * XP shower (as described by the owner): standing under the machine, ONE lever starts and stops it.
 * While it runs, bottles break and green XP orbs gather under the player, who absorbs them slowly
 * (slower above level 10). Orbs left on the ground are wasted, so:
 *   lever on -> when too many orbs lie around: lever off -> wait until no orbs are left -> lever on again
 *   until the player reaches the target level -> lever off -> wait until the last orbs are absorbed.
 * The lever position comes from /donutauto lever set (looking at it). Walk to the shower spot first (WalkTask).
 * If no XP comes for 30 seconds the machine is switched off and the task stops (probably no bottles left).
 */
public class XpShowerTask implements Task {
	private enum S { RUN, WAIT_ABSORB, FINISH_OFF, FINISH_WAIT, IDLE_OFF }

	private final int target;
	private S s = S.RUN;
	private BlockPos lever;
	private String error;
	private int pressedWait;
	private int tries;
	private int calm;
	private int idle;
	private int lastKey = -1;
	private int ticks;

	public XpShowerTask(int target) {
		this.target = target;
	}

	@Override
	public String name() {
		return "xp shower to level " + target;
	}

	private boolean fail(MinecraftClient client, String why) {
		DonutAutoClient.TASKS.stop(client, name() + ": " + why);
		return false;
	}

	private int orbs(MinecraftClient client, ClientPlayerEntity p) {
		return client.world.getEntitiesByClass(ExperienceOrbEntity.class,
			p.getBoundingBox().expand(Config.get().showerOrbRadius), e -> true).size();
	}

	/** One right-click on the lever, like a player. */
	private boolean press(MinecraftClient client, ClientPlayerEntity p) {
		Vec3d center = Vec3d.ofCenter(lever);
		Vec3d eye = p.getEyePos();
		if (eye.distanceTo(center) > 4.5) return false;
		Direction face = Direction.getFacing(eye.x - center.x, eye.y - center.y, eye.z - center.z);
		Vec3d hit = center.add(face.getOffsetX() * 0.5, face.getOffsetY() * 0.5, face.getOffsetZ() * 0.5);
		client.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(hit, face, lever, false));
		p.swingHand(Hand.MAIN_HAND);
		return true;
	}

	/** 1 = the lever is in the wanted state, 0 = still working on it, -1 = failed (reason in "error"). */
	private int setLever(MinecraftClient client, ClientPlayerEntity p, boolean on) {
		BlockState st = client.world.getBlockState(lever);
		if (!(st.getBlock() instanceof LeverBlock)) {
			error = "there is no lever at the saved position (run /donutauto lever set again)";
			return -1;
		}
		if (st.get(LeverBlock.POWERED) == on) {
			pressedWait = 0;
			tries = 0;
			return 1;
		}
		if (pressedWait > 0) {
			if (--pressedWait == 0 && ++tries > 3) {
				error = "the lever did not change after 3 clicks";
				return -1;
			}
			return 0;
		}
		if (!press(client, p)) {
			error = "too far from the lever (walk to the shower spot first)";
			return -1;
		}
		pressedWait = 15;
		return 0;
	}

	@Override
	public boolean tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null) return fail(client, "no world");
		Config cfg = Config.get();
		if (lever == null) {
			Config.Loc l = cfg.lever;
			if (l == null) return fail(client, "lever not set: look at it and run /donutauto lever set");
			if (!l.dim.equals(client.world.getRegistryKey().getValue().toString())) return fail(client, "the lever is in another dimension");
			lever = BlockPos.ofFloored(l.x, l.y, l.z);
		}
		ticks++;

		int level = p.experienceLevel;
		int key = level * 10000 + (int) (p.experienceProgress * 9999);
		if (key != lastKey) {
			lastKey = key;
			idle = 0;
			DonutAutoClient.TASKS.markProgress();
		}
		int orbs = orbs(client, p);
		if (orbs > 0) idle = 0;

		switch (s) {
			case RUN -> {
				if (level >= target) {
					s = S.FINISH_OFF;
					return false;
				}
				int r = setLever(client, p, true);
				if (r < 0) return fail(client, error);
				if (r == 0) return false;
				if (orbs > cfg.showerMaxOrbs) {
					Alerts.info(name() + ": " + orbs + " orbs on the ground, switching off");
					calm = 0;
					s = S.WAIT_ABSORB;
				} else if (orbs == 0 && ++idle > 600) {
					s = S.IDLE_OFF;
				}
			}
			case WAIT_ABSORB -> {
				int r = setLever(client, p, false);
				if (r < 0) return fail(client, error);
				if (r == 0) return false;
				DonutAutoClient.TASKS.markProgress();
				if (orbs == 0) {
					if (++calm >= 20) {
						calm = 0;
						ticks = 0;
						s = level >= target ? S.FINISH_WAIT : S.RUN;
					}
				} else {
					calm = 0;
				}
			}
			case FINISH_OFF -> {
				int r = setLever(client, p, false);
				if (r < 0) return fail(client, error);
				if (r == 1) {
					calm = 0;
					ticks = 0;
					s = S.FINISH_WAIT;
				}
			}
			case FINISH_WAIT -> {
				DonutAutoClient.TASKS.markProgress();
				if (orbs == 0) calm++;
				else calm = 0;
				if (calm >= 20 || ticks > 1200) {
					Alerts.notifyUser(name() + ": done, level " + p.experienceLevel);
					return true;
				}
			}
			case IDLE_OFF -> {
				int r = setLever(client, p, false);
				if (r < 0) return fail(client, error);
				if (r == 1) return fail(client, "no XP came for 30 seconds; the machine is off (out of bottles?)");
			}
		}
		return false;
	}

	/** Best effort: do not leave the machine running when the task is stopped. */
	@Override
	public void onStop(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null || client.interactionManager == null || lever == null) return;
		BlockState st = client.world.getBlockState(lever);
		if (st.getBlock() instanceof LeverBlock && st.get(LeverBlock.POWERED)) press(client, p);
	}
}
