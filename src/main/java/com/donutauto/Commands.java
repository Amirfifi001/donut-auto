package com.donutauto;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.block.LeverBlock;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * /donutauto start | stop | status | sethome | reload
 *            friend add|remove <name>
 *            loc set|remove|go <name> | loc list
 *            jobs                  (check the "jobs" list in the config; /donutauto start or key J runs it)
 *            dumpnext [count]      (writes the next menu(s) you open to a file)
 *            anvil                 (cost plan for the armor recipe)
 *            anvil run <piece> <count>                         (enchant loose armor with the books in the inventory)
 *            buyanvil [stacks]     (buy the cheapest full stack of anvils on the AH)
 *            buystack <term> <itemId> <stacks> <maxPrice>  (cheapest full stack on the AH; term "emerald_block" = /ah emerald block)
 *            fillshulker           (all enchanted books into the nearest shulker box)
 *            craftemerald          (emerald blocks -> emeralds)
 *            anvilspot scan [radius]  (save every anvil within the radius, default 4, max 10)
 *            anvilspot add|clear|list (look at where an anvil stands, or at a block face where one should go)
 *            anvilplace            (fill every empty saved anvil spot from the inventory)
 *            lever set             (look at the XP shower lever, then run this)
 *            shower <loc> <level>  (walk to the saved spot, run the shower until this level)
 *            buyxp <bottles> <pricePerBottle>                  (create an XP bottle order in /orders and wait for it)
 *            sellah <count> <price>                            (list shulker boxes with /ah sell, e.g. 2m)
 *            buybooks <loc> <enchant> <level> <count> <maxEmeralds> (walk to a saved villager spot, buy books)
 */
public final class Commands {
	private static final List<String> ARMOR_PIECES = List.of("helmet", "chestplate", "leggings", "boots");

	private Commands() {}

	public static void register() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
			dispatcher.register(ClientCommandManager.literal("donutauto")
				.then(ClientCommandManager.literal("start").executes(ctx -> {
					if (!DonutAutoClient.TASKS.start(MinecraftClient.getInstance())) return startRejected(ctx);
					return 1;
				}))
				.then(ClientCommandManager.literal("stop").executes(ctx -> {
					DonutAutoClient.TASKS.stop(MinecraftClient.getInstance(), "stopped by command");
					return 1;
				}))
				.then(ClientCommandManager.literal("panic").executes(ctx -> {
					DonutAutoClient.panic(MinecraftClient.getInstance());
					return 1;
				}))
				.then(ClientCommandManager.literal("resume").executes(ctx -> {
					if (!DonutAutoClient.TASKS.unlock()) {
						say(ctx, "emergency stop is not active");
						return 0;
					}
					say(ctx, "automatic controls unlocked; previous tasks were cancelled");
					return 1;
				}))
				.then(ClientCommandManager.literal("jobs").executes(ctx -> {
					List<String> jobs = Config.get().jobs;
					if (jobs.isEmpty()) {
						say(ctx, "no jobs in config/donutauto.json (key \"jobs\"); start runs only the heartbeat test");
						return 1;
					}
					Jobs.Result r = Jobs.parse(jobs);
					say(ctx, r.error() == null ? "jobs OK: " + r.tasks().size() + " tasks" : "jobs invalid: " + r.error());
					return r.error() == null ? 1 : 0;
				}))
				.then(ClientCommandManager.literal("status").executes(ctx -> {
					status(ctx);
					return 1;
				}))
				.then(ClientCommandManager.literal("sethome").executes(ctx -> {
					setHome(ctx);
					return 1;
				}))
				.then(ClientCommandManager.literal("reload").executes(ctx -> {
					Config.reload();
					say(ctx, "config reloaded");
					return 1;
				}))
				.then(ClientCommandManager.literal("anvil")
					.executes(ctx -> {
						anvilPlan(ctx);
						return 1;
					})
					.then(ClientCommandManager.literal("run")
						.then(ClientCommandManager.argument("piece", StringArgumentType.word())
							.then(ClientCommandManager.argument("count", IntegerArgumentType.integer(1, 108)).executes(ctx -> {
								String piece = StringArgumentType.getString(ctx, "piece").toLowerCase();
								if (!ARMOR_PIECES.contains(piece)) {
									say(ctx, "piece must be one of " + ARMOR_PIECES);
									return 0;
								}
								int n = IntegerArgumentType.getInteger(ctx, "count");
								if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new AnvilTask(piece, n))) {
									return startRejected(ctx);
								}
								return 1;
							})))))
				.then(ClientCommandManager.literal("buybooks")
					.then(ClientCommandManager.argument("villager", StringArgumentType.word())
						.then(ClientCommandManager.argument("enchant", StringArgumentType.word())
							.then(ClientCommandManager.argument("level", IntegerArgumentType.integer(1, 5))
								.then(ClientCommandManager.argument("count", IntegerArgumentType.integer(1, 2304))
									.then(ClientCommandManager.argument("maxEmeralds", IntegerArgumentType.integer(1, 64)).executes(ctx -> {
										String enchant = StringArgumentType.getString(ctx, "enchant").toLowerCase();
										if (AnvilPlanner.parse(enchant + ":" + IntegerArgumentType.getInteger(ctx, "level")) == null) {
											say(ctx, "unknown enchantment or level, example: buybooks lib mending 1 12 20");
											return 0;
										}
										if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(),
											new WalkTask(StringArgumentType.getString(ctx, "villager")),
											new BuyBooksTask(enchant, IntegerArgumentType.getInteger(ctx, "level"),
												IntegerArgumentType.getInteger(ctx, "count"), IntegerArgumentType.getInteger(ctx, "maxEmeralds")))) {
											return startRejected(ctx);
										}
										return 1;
									})))))))
				.then(ClientCommandManager.literal("lever")
					.then(ClientCommandManager.literal("set").executes(ctx -> {
						setLever(ctx);
						return 1;
					})))
				.then(ClientCommandManager.literal("shower")
					.then(ClientCommandManager.argument("loc", StringArgumentType.word())
						.then(ClientCommandManager.argument("level", IntegerArgumentType.integer(1, 100)).executes(ctx -> {
							String loc = StringArgumentType.getString(ctx, "loc");
							if (!Config.get().locations.containsKey(loc)) {
								say(ctx, "unknown location " + loc + " (stand at the shower spot and run /donutauto loc set " + loc + ")");
								return 0;
							}
							if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new WalkTask(loc),
								new XpShowerTask(IntegerArgumentType.getInteger(ctx, "level")))) {
								return startRejected(ctx);
							}
							return 1;
						}))))
				.then(ClientCommandManager.literal("buyanvil")
					.executes(ctx -> {
						if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new BuyAnvilTask(1))) return startRejected(ctx);
						return 1;
					})
					.then(ClientCommandManager.argument("stacks", IntegerArgumentType.integer(1, 9)).executes(ctx -> {
						if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new BuyAnvilTask(IntegerArgumentType.getInteger(ctx, "stacks")))) {
							return startRejected(ctx);
						}
						return 1;
					})))
				.then(ClientCommandManager.literal("buystack")
					.then(ClientCommandManager.argument("term", StringArgumentType.word())
						.then(ClientCommandManager.argument("itemId", StringArgumentType.word())
							.then(ClientCommandManager.argument("stacks", IntegerArgumentType.integer(1, 9))
								.then(ClientCommandManager.argument("maxPrice", StringArgumentType.word()).executes(ctx -> {
									long cap = PriceParser.parse(StringArgumentType.getString(ctx, "maxPrice"));
									if (cap < 1) {
										say(ctx, "maxPrice like 3m or 2500000");
										return 0;
									}
									if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new BuyStackTask(
										StringArgumentType.getString(ctx, "term"), StringArgumentType.getString(ctx, "itemId"),
										IntegerArgumentType.getInteger(ctx, "stacks"), cap))) {
										return startRejected(ctx);
									}
									return 1;
								}))))))
				.then(ClientCommandManager.literal("fillshulker").executes(ctx -> {
					if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new FillShulkerTask())) return startRejected(ctx);
					return 1;
				}))
				.then(ClientCommandManager.literal("bookshelf")
					.then(ClientCommandManager.argument("count", IntegerArgumentType.integer(1, 256)).executes(ctx -> {
						if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new BookshelfTask(IntegerArgumentType.getInteger(ctx, "count")))) return startRejected(ctx);
						return 1;
					})))
				.then(ClientCommandManager.literal("craftemerald").executes(ctx -> {
					if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new CraftEmeraldTask())) return startRejected(ctx);
					return 1;
				}))
				.then(ClientCommandManager.literal("anvilspot")
					.then(ClientCommandManager.literal("add").executes(ctx -> {
						anvilSpotAdd(ctx);
						return 1;
					}))
					.then(ClientCommandManager.literal("record")
						.then(ClientCommandManager.literal("on").executes(ctx -> {
							AnvilRecorder.on = true;
							say(ctx, "record mode ON: every anvil you place is saved where it lands");
							return 1;
						}))
						.then(ClientCommandManager.literal("off").executes(ctx -> {
							AnvilRecorder.on = false;
							say(ctx, "record mode OFF, " + Config.get().anvilSpots.size() + " spots saved");
							return 1;
						})))
					.then(ClientCommandManager.literal("scan").executes(ctx -> {
						anvilSpotScan(ctx, 4);
						return 1;
					}).then(ClientCommandManager.argument("radius", IntegerArgumentType.integer(1, 30)).executes(ctx -> {
						anvilSpotScan(ctx, IntegerArgumentType.getInteger(ctx, "radius"));
						return 1;
					})))
					.then(ClientCommandManager.literal("clear").executes(ctx -> {
						Config cfg = Config.get();
						cfg.anvilSpots.clear();
						cfg.save();
						say(ctx, "anvil spots cleared");
						return 1;
					}))
					.then(ClientCommandManager.literal("list").executes(ctx -> {
						Config cfg = Config.get();
						say(ctx, cfg.anvilSpots.size() + " anvil spots");
						cfg.anvilSpots.forEach(l -> say(ctx, (int) l.x + " " + (int) l.y + " " + (int) l.z));
						return 1;
					})))
				.then(ClientCommandManager.literal("anvilplace").executes(ctx -> {
					if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new AnvilPlaceTask())) return startRejected(ctx);
					return 1;
				}))
				.then(ClientCommandManager.literal("buyxp")
					.then(ClientCommandManager.argument("bottles", IntegerArgumentType.integer(1, 100000))
						.then(ClientCommandManager.argument("price", IntegerArgumentType.integer(1)).executes(ctx -> {
							if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(),
								new BuyXpTask(IntegerArgumentType.getInteger(ctx, "bottles"), IntegerArgumentType.getInteger(ctx, "price")))) {
								return startRejected(ctx);
							}
							return 1;
						}))))
				.then(ClientCommandManager.literal("stash")
					.then(ClientCommandManager.literal("set").executes(ctx -> {
						MinecraftClient mc = MinecraftClient.getInstance();
						if (!(mc.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK || mc.world == null) {
							say(ctx, "look at the chest first");
							return 0;
						}
						BlockPos bp = hit.getBlockPos();
						Config.Loc l = new Config.Loc();
						l.x = bp.getX();
						l.y = bp.getY();
						l.z = bp.getZ();
						l.dim = mc.world.getRegistryKey().getValue().toString();
						Config.get().stashChest = l;
						Config.get().save();
						say(ctx, "stash chest saved: " + bp.toShortString());
						return 1;
					}))
					.then(ClientCommandManager.literal("put")
						.then(ClientCommandManager.argument("item", StringArgumentType.word()).executes(ctx -> {
							net.minecraft.item.Item it = StashTask.parseItem(StringArgumentType.getString(ctx, "item"));
							if (it == null) { say(ctx, "unknown item"); return 0; }
							if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new StashTask(StashTask.Mode.PUT, it, 0))) return startRejected(ctx);
							return 1;
						})))
					.then(ClientCommandManager.literal("take")
						.then(ClientCommandManager.argument("item", StringArgumentType.word())
							.then(ClientCommandManager.argument("count", IntegerArgumentType.integer(1, 2304)).executes(ctx -> {
								net.minecraft.item.Item it = StashTask.parseItem(StringArgumentType.getString(ctx, "item"));
								if (it == null) { say(ctx, "unknown item"); return 0; }
								if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new StashTask(StashTask.Mode.TAKE, it, IntegerArgumentType.getInteger(ctx, "count")))) return startRejected(ctx);
								return 1;
							})))))
				.then(ClientCommandManager.literal("buyempty")
					.then(ClientCommandManager.argument("books", IntegerArgumentType.integer(1, 10000))
						.then(ClientCommandManager.argument("price", IntegerArgumentType.integer(1)).executes(ctx -> {
							if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(),
								new BuyXpTask(net.minecraft.item.Items.BOOK, "book", IntegerArgumentType.getInteger(ctx, "books"), IntegerArgumentType.getInteger(ctx, "price"), Config.get().maxBookPrice))) {
								return startRejected(ctx);
							}
							return 1;
						}))))
				.then(ClientCommandManager.literal("sellah")
					.then(ClientCommandManager.argument("count", IntegerArgumentType.integer(1, 18))
						.then(ClientCommandManager.argument("price", StringArgumentType.word()).executes(ctx -> {
							String price = StringArgumentType.getString(ctx, "price").toLowerCase();
							if (!SellAhTask.PRICE.matcher(price).matches()) {
								say(ctx, "price must look like 2m, 500k or 1500000");
								return 0;
							}
							if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(),
								new SellAhTask(IntegerArgumentType.getInteger(ctx, "count"), price))) {
								return startRejected(ctx);
							}
							return 1;
						}))))
				.then(ClientCommandManager.literal("dumpnext")
					.executes(ctx -> {
						DonutAutoClient.GUIWATCH.arm(1);
						say(ctx, "open a menu now, it will be saved to config/");
						return 1;
					})
					.then(ClientCommandManager.argument("count", IntegerArgumentType.integer(0, 50)).executes(ctx -> {
						int n = IntegerArgumentType.getInteger(ctx, "count");
						DonutAutoClient.GUIWATCH.arm(n);
						say(ctx, n == 0 ? "menu saving stopped" : "the next " + n + " menus (and chat lines) will be saved to config/donutauto-menus.txt");
						return 1;
					})))
				.then(ClientCommandManager.literal("friend")
					.then(ClientCommandManager.literal("add")
						.then(ClientCommandManager.argument("name", StringArgumentType.word()).executes(ctx -> {
							String name = StringArgumentType.getString(ctx, "name");
							Config cfg = Config.get();
							if (!cfg.friends.contains(name)) cfg.friends.add(name);
							cfg.save();
							say(ctx, "friend added: " + name);
							return 1;
						})))
					.then(ClientCommandManager.literal("remove")
						.then(ClientCommandManager.argument("name", StringArgumentType.word()).executes(ctx -> {
							String name = StringArgumentType.getString(ctx, "name");
							Config cfg = Config.get();
							cfg.friends.removeIf(f -> f.equalsIgnoreCase(name));
							cfg.save();
							say(ctx, "friend removed: " + name);
							return 1;
						}))))
				.then(ClientCommandManager.literal("loc")
					.then(ClientCommandManager.literal("list").executes(ctx -> {
						Config cfg = Config.get();
						if (cfg.locations.isEmpty()) say(ctx, "no locations saved");
						cfg.locations.forEach((n, l) -> say(ctx,
							n + ": " + (int) l.x + " " + (int) l.y + " " + (int) l.z + " (" + l.dim + ")"));
						return 1;
					}))
					.then(ClientCommandManager.literal("set")
						.then(ClientCommandManager.argument("name", StringArgumentType.word()).executes(ctx -> {
							setLoc(ctx, StringArgumentType.getString(ctx, "name"));
							return 1;
						})))
					.then(ClientCommandManager.literal("remove")
						.then(ClientCommandManager.argument("name", StringArgumentType.word()).executes(ctx -> {
							String name = StringArgumentType.getString(ctx, "name");
							Config cfg = Config.get();
							boolean removed = cfg.locations.remove(name) != null;
							cfg.save();
							say(ctx, removed ? "removed " + name : "no such location: " + name);
							return 1;
						})))
					.then(ClientCommandManager.literal("go")
						.then(ClientCommandManager.argument("name", StringArgumentType.word()).executes(ctx -> {
							String name = StringArgumentType.getString(ctx, "name");
							if (!DonutAutoClient.TASKS.startWith(MinecraftClient.getInstance(), new WalkTask(name))) {
								return startRejected(ctx);
							}
							return 1;
						}))))
			));
	}

	private static int startRejected(CommandContext<FabricClientCommandSource> ctx) {
		if (DonutAutoClient.TASKS.isHalted()) say(ctx, "emergency stop active; use /donutauto resume");
		else if (DonutAutoClient.TASKS.isRunning()) say(ctx, "a task is already running; stop it first");
		else say(ctx, "not in a world");
		return 0;
	}

	private static void status(CommandContext<FabricClientCommandSource> ctx) {
		Config cfg = Config.get();
		say(ctx, "tasks: " + DonutAutoClient.TASKS.describe());
		say(ctx, "join/home: " + DonutAutoClient.POSTJOIN.describe() + ", home set: " + cfg.homeSet);
		say(ctx, "reconnect: " + DonutAutoClient.RECONNECT.describe());
		say(ctx, "ping: " + DonutAutoClient.LAG.ping() + " ms, lagging: " + DonutAutoClient.LAG.isLagging());
		say(ctx, "breaks: " + DonutAutoClient.SCHEDULE.describe());
		say(ctx, "locations: " + cfg.locations.size() + ", friends: " + cfg.friends.size());
	}

	private static void setHome(CommandContext<FabricClientCommandSource> ctx) {
		MinecraftClient client = MinecraftClient.getInstance();
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null) {
			say(ctx, "not in a world");
			return;
		}
		Config cfg = Config.get();
		cfg.homeX = p.getX();
		cfg.homeY = p.getY();
		cfg.homeZ = p.getZ();
		cfg.homeDimension = client.world.getRegistryKey().getValue().toString();
		cfg.homeSet = true;
		cfg.save();
		say(ctx, "home saved: " + (int) cfg.homeX + " " + (int) cfg.homeY + " " + (int) cfg.homeZ + " in " + cfg.homeDimension);
	}

	/** Saves every anvil that stands within 4 blocks of the player as an anvil spot (stand among your anvils and run it once). */
	private static void anvilSpotScan(CommandContext<FabricClientCommandSource> ctx, int radius) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.player == null || client.world == null) {
			say(ctx, "not in a world");
			return;
		}
		Config cfg = Config.get();
		String dim = client.world.getRegistryKey().getValue().toString();
		BlockPos base = client.player.getBlockPos();
		int added = 0;
		for (int dx = -radius; dx <= radius; dx++) {
			for (int dy = -radius; dy <= radius; dy++) {
				for (int dz = -radius; dz <= radius; dz++) {
					BlockPos pos = base.add(dx, dy, dz);
					if (!client.world.getBlockState(pos).isIn(net.minecraft.registry.tag.BlockTags.ANVIL)) continue;
					boolean known = false;
					for (Config.Loc l : cfg.anvilSpots) {
						if ((int) l.x == pos.getX() && (int) l.y == pos.getY() && (int) l.z == pos.getZ() && l.dim.equals(dim)) known = true;
					}
					if (known) continue;
					Config.Loc loc = new Config.Loc();
					loc.x = pos.getX();
					loc.y = pos.getY();
					loc.z = pos.getZ();
					loc.dim = dim;
					cfg.anvilSpots.add(loc);
					added++;
				}
			}
		}
		cfg.save();
		say(ctx, added + " anvil spots added, " + cfg.anvilSpots.size() + " in total");
	}

	private static void anvilSpotAdd(CommandContext<FabricClientCommandSource> ctx) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.player == null || client.world == null) {
			say(ctx, "not in a world");
			return;
		}
		if (!(client.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
			say(ctx, "look at an anvil, or at the block face where an anvil should go");
			return;
		}
		BlockPos pos = hit.getBlockPos();
		if (!client.world.getBlockState(pos).isIn(net.minecraft.registry.tag.BlockTags.ANVIL)) pos = pos.offset(hit.getSide());
		Config cfg = Config.get();
		String dim = client.world.getRegistryKey().getValue().toString();
		for (Config.Loc l : cfg.anvilSpots) {
			if ((int) l.x == pos.getX() && (int) l.y == pos.getY() && (int) l.z == pos.getZ() && l.dim.equals(dim)) {
				say(ctx, "this spot is already saved");
				return;
			}
		}
		Config.Loc loc = new Config.Loc();
		loc.x = pos.getX();
		loc.y = pos.getY();
		loc.z = pos.getZ();
		loc.dim = dim;
		cfg.anvilSpots.add(loc);
		cfg.save();
		say(ctx, "anvil spot " + cfg.anvilSpots.size() + " saved at " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
	}

	private static void setLever(CommandContext<FabricClientCommandSource> ctx) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.player == null || client.world == null) {
			say(ctx, "not in a world");
			return;
		}
		if (!(client.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
			say(ctx, "look at the lever (close to it) and run this again");
			return;
		}
		BlockPos pos = hit.getBlockPos();
		if (!(client.world.getBlockState(pos).getBlock() instanceof LeverBlock)) {
			say(ctx, "that block is not a lever: " + client.world.getBlockState(pos).getBlock().getName().getString());
			return;
		}
		Config.Loc loc = new Config.Loc();
		loc.x = pos.getX();
		loc.y = pos.getY();
		loc.z = pos.getZ();
		loc.dim = client.world.getRegistryKey().getValue().toString();
		Config cfg = Config.get();
		cfg.lever = loc;
		cfg.save();
		say(ctx, "lever saved at " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
	}

	private static void setLoc(CommandContext<FabricClientCommandSource> ctx, String name) {
		MinecraftClient client = MinecraftClient.getInstance();
		ClientPlayerEntity p = client.player;
		if (p == null || client.world == null) {
			say(ctx, "not in a world");
			return;
		}
		Config.Loc loc = new Config.Loc();
		loc.x = p.getX();
		loc.y = p.getY();
		loc.z = p.getZ();
		loc.dim = client.world.getRegistryKey().getValue().toString();
		Config cfg = Config.get();
		cfg.locations.put(name, loc);
		cfg.save();
		say(ctx, "location " + name + " saved: " + (int) loc.x + " " + (int) loc.y + " " + (int) loc.z);
	}

	private static void anvilPlan(CommandContext<FabricClientCommandSource> ctx) {
		Config cfg = Config.get();
		if (cfg.shulkersPerSet < 1 || cfg.recipe.size() != ARMOR_PIECES.size()
			|| !cfg.recipe.keySet().containsAll(ARMOR_PIECES)) {
			say(ctx, "expected a positive shulker count and recipes for helmet, chestplate, leggings and boots");
			return;
		}
		Map<String, AnvilPlanner.Plan> plans = new LinkedHashMap<>();
		Map<AnvilPlanner.Enchant, Integer> bookCounts = new LinkedHashMap<>();
		long perShulker = 0;
		for (String piece : ARMOR_PIECES) {
			List<String> specs = cfg.recipe.get(piece);
			if (specs == null || specs.isEmpty()) {
				say(ctx, piece + ": no enchantments configured");
				return;
			}
			List<AnvilPlanner.Enchant> books = new ArrayList<>();
			for (String spec : specs) {
				AnvilPlanner.Enchant enchant = AnvilPlanner.parse(spec);
				if (enchant == null) {
					say(ctx, piece + ": unsupported enchantment or invalid level");
					return;
				}
				if (!AnvilPlanner.canApplyTo(piece, enchant)) {
					say(ctx, piece + ": cannot apply " + enchant);
					return;
				}
				books.add(enchant);
			}
			AnvilPlanner.Plan plan;
			try {
				plan = AnvilPlanner.best(books);
			} catch (IllegalArgumentException e) {
				say(ctx, piece + ": " + e.getMessage());
				return;
			}
			if (!plan.possible()) {
				say(ctx, piece + ": TOO EXPENSIVE (steps: " + plan.stepCosts() + ")");
				return;
			}
			plans.put(piece, plan);
			books.forEach(book -> bookCounts.merge(book, 1, Integer::sum));
			perShulker += plan.xpPoints();
		}
		plans.forEach((piece, plan) -> say(ctx, piece + ": " + plan.order() + " | steps " + plan.stepCosts()
			+ " | " + plan.totalLevels() + " levels, " + plan.xpPoints() + " xp"));
		long perSet = perShulker * cfg.shulkersPerSet;
		say(ctx, "one shulker (4 pieces): " + perShulker + " xp points");
		say(ctx, "one set (" + cfg.shulkersPerSet + " shulkers): " + perSet + " xp points, about "
			+ Math.round(XpMath.bottlesFor(perSet)) + " bottles at 7 points each");
		bookCounts.forEach((book, count) -> say(ctx, book + ": " + (long) count * cfg.shulkersPerSet + " books per set"));
	}

	private static void say(CommandContext<FabricClientCommandSource> ctx, String text) {
		ctx.getSource().sendFeedback(Text.literal("[DonutAuto] " + text));
	}
}
