package com.donutauto;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Walks in a straight line to a point using the normal movement keys, turning gradually.
 * Jumps when it is stuck and gives up after a timeout. Always releases the keys when it ends.
 * No pathfinding: use waypoints (named locations) for anything that is not a clear straight line.
 */
public class Walker {
	public enum Result { RUNNING, ARRIVED, FAILED }

	private Vec3d target;
	private double tolerance;
	private int timeout;
	private int ticks;
	private int stuckTicks;
	private Vec3d lastPos;
	private boolean forwardHeld;
	private boolean jumpHeld;
	private String failReason = "";

	public String failReason() {
		return failReason;
	}

	public void start(Vec3d target, double tolerance, int timeoutTicks) {
		this.target = target;
		this.tolerance = tolerance;
		this.timeout = timeoutTicks;
		this.ticks = 0;
		this.stuckTicks = 0;
		this.lastPos = null;
		this.failReason = "";
	}

	public Result tick(MinecraftClient client) {
		ClientPlayerEntity p = client.player;
		if (p == null || target == null) return fail(client, "no player");
		if (client.currentScreen != null) return fail(client, "a screen is open");
		if (++ticks > timeout) return fail(client, "timeout");

		double dx = target.x - p.getX();
		double dz = target.z - p.getZ();
		double flat = Math.sqrt(dx * dx + dz * dz);
		if (flat <= tolerance && Math.abs(target.y - p.getY()) <= 2.5) {
			release(client);
			return Result.ARRIVED;
		}

		// turn at most 35 degrees per tick
		float wanted = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
		float delta = MathHelper.wrapDegrees(wanted - p.getYaw());
		p.setYaw(p.getYaw() + MathHelper.clamp(delta, -35f, 35f));

		boolean forward = Math.abs(delta) < 60f;
		if (forward || forwardHeld) client.options.forwardKey.setPressed(forward);
		forwardHeld = forward;

		// stuck check every 10 ticks
		if (ticks % 10 == 0) {
			Vec3d pos = p.getPos();
			if (lastPos != null && pos.distanceTo(lastPos) < 0.15) {
				stuckTicks += 10;
			} else {
				stuckTicks = 0;
			}
			lastPos = pos;
		}
		boolean jump = stuckTicks >= 20;
		if (jump || jumpHeld) client.options.jumpKey.setPressed(jump);
		jumpHeld = jump;
		if (stuckTicks >= 100) return fail(client, "stuck");

		return Result.RUNNING;
	}

	public void release(MinecraftClient client) {
		if (forwardHeld) client.options.forwardKey.setPressed(false);
		if (jumpHeld) client.options.jumpKey.setPressed(false);
		forwardHeld = false;
		jumpHeld = false;
	}

	public void pause(MinecraftClient client) {
		release(client);
		stuckTicks = 0;
		lastPos = null;
	}

	private Result fail(MinecraftClient client, String reason) {
		failReason = reason;
		release(client);
		return Result.FAILED;
	}
}
