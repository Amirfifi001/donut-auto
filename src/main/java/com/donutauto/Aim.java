package com.donutauto;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.Vec3d;

/** Turns the player to look at a point (the server learns the direction from the normal movement packets). */
public final class Aim {
	private Aim() {}

	public static void at(ClientPlayerEntity p, Vec3d target) {
		Vec3d d = target.subtract(p.getEyePos());
		double flat = Math.sqrt(d.x * d.x + d.z * d.z);
		p.setYaw((float) (Math.toDegrees(Math.atan2(d.z, d.x)) - 90.0));
		p.setPitch((float) -Math.toDegrees(Math.atan2(d.y, flat)));
	}
}
