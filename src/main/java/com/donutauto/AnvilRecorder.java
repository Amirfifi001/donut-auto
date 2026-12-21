package com.donutauto;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;

import java.util.ArrayList;
import java.util.List;

/** Record mode: while on, every anvil you place by hand is saved as an anvil spot, exactly where it lands. No radius, no standing rules. */
public final class AnvilRecorder {
	public static boolean on;
	private static final class Pending {
		final BlockPos pos;
		int age;
		Pending(BlockPos pos) { this.pos = pos; }
	}
	private static final List<Pending> PENDING = new ArrayList<>();

	private AnvilRecorder() {}

	public static void init() {
		UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
			if (!on || !world.isClient()) return ActionResult.PASS;
			ItemStack st = player.getStackInHand(hand);
			if (!(st.getItem() instanceof BlockItem bi) || !bi.getBlock().getDefaultState().isIn(BlockTags.ANVIL)) return ActionResult.PASS;
			BlockPos pos = hit.getBlockPos();
			BlockState at = world.getBlockState(pos);
			if (!at.isReplaceable()) pos = pos.offset(hit.getSide());
			PENDING.add(new Pending(pos));
			return ActionResult.PASS;
		});
	}

	public static void tick(MinecraftClient client) {
		if (client.world == null || PENDING.isEmpty()) return;
		String dim = client.world.getRegistryKey().getValue().toString();
		Config cfg = Config.get();
		PENDING.removeIf(pd -> {
			pd.age++;
			if (client.world.getBlockState(pd.pos).isIn(BlockTags.ANVIL)) {
				for (Config.Loc l : cfg.anvilSpots) {
					if ((int) l.x == pd.pos.getX() && (int) l.y == pd.pos.getY() && (int) l.z == pd.pos.getZ() && l.dim.equals(dim)) return true;
				}
				Config.Loc loc = new Config.Loc();
				loc.x = pd.pos.getX();
				loc.y = pd.pos.getY();
				loc.z = pd.pos.getZ();
				loc.dim = dim;
				cfg.anvilSpots.add(loc);
				cfg.save();
				Alerts.notifyLocal("anvil spot saved (" + cfg.anvilSpots.size() + " in total)");
				return true;
			}
			return pd.age > 20;
		});
	}
}
