package com.donutauto;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** All settings. Saved to config/donutauto.json; edit the file and run /donutauto reload. */
public class Config {

	/** A named place: dimension + position. Used for villagers, the XP shower, the AH spot, home... */
	public static class Loc {
		public double x;
		public double y;
		public double z;
		public String dim = "";
	}

	// ---- reconnect ----
	public boolean autoReconnect = true;
	/** Wait before reconnect attempt 1, 2, 3...; the last value repeats. */
	public int[] reconnectBackoffSeconds = {30, 60, 120, 300};
	/** How long to stay away after an emergency leave. */
	public int reconnectAfterDangerMinutes = 10;
	/** After this many emergency leaves in a row, stop reconnecting and tell the owner. */
	public int maxDangerLeaves = 5;

	// ---- safety ----
	public int dangerRadius = 40;
	public List<String> friends = new ArrayList<>();
	public boolean leaveOnDamage = true;
	/** A health drop smaller than this is ignored when no other player is within 64 blocks. */
	public float minDamageToLeave = 3.0f;
	/** Leave at once when an end crystal, TNT or TNT minecart is seen within hazardRadius blocks (before any damage). */
	public boolean leaveOnExplosive = true;
	public int hazardRadius = 16;
	public double minHealth = 8.0;
	/** Stop the tasks when they make no progress for this long. */
	public int stuckSeconds = 120;
	/** Stop the tasks if we get moved more than this many blocks in one tick (admin, wrong teleport). 0 = off. */
	public double teleportAlertBlocks = 12.0;
	public boolean alertInventoryFull = true;

	// ---- lag ----
	/** Tasks pause while the ping stays above this for lagSeconds, and continue when it is back to normal. */
	public int maxPingMs = 600;
	public int lagSeconds = 3;

	// ---- breaks (stamina) ----
	public boolean scheduleEnabled = false;
	public int workMinutes = 180;
	public int breakMinutes = 15;
	/** "pause" = stand still and wait, "disconnect" = leave the server and come back after the break. */
	public String breakMode = "pause";

	// ---- chat ----
	public boolean logChat = false;
	public boolean alertOnOwnName = true;
	public List<String> alertWords = new ArrayList<>();
	public boolean stopOnAlertWord = false;

	// ---- auto eat ----
	public boolean autoEat = true;
	public int eatBelowFood = 14;

	// ---- home check after joining ----
	public boolean runHomeAfterJoin = true;
	public String homeCommand = "home";
	public boolean homeSet = false;
	public double homeX;
	public double homeY;
	public double homeZ;
	public String homeDimension = "";
	public double homeRadius = 6.0;
	public int homeTeleportWaitSeconds = 15;
	public int homeMaxAttempts = 3;
	public int settleSecondsAfterJoin = 5;

	// ---- anvil buying (BuyAnvilTask) ----
	/** Only listings of exactly this many anvils count as "a stack". */
	public int anvilStackSize = 64;
	/** Refuse a stack that costs more than this (the lore price is rounded by the server). */
	public long maxAnvilStackPrice = 5_000_000;
	/** Item ids (without "minecraft:") that may be bought. Damaged anvils break soonest, so they are off by default; add "damaged_anvil" to buy them too. */
	public List<String> anvilKinds = new ArrayList<>(List.of("anvil", "chipped_anvil"));

	// ---- anvil spots (AnvilPlaceTask): the block spaces where an anvil should stand ----
	public List<Loc> anvilSpots = new ArrayList<>();

	// ---- XP shower (XpShowerTask) ----
	/** The shower lever (/donutauto lever set while looking at it). */
	public Loc lever;
	/** Lever off when more XP orbs than this lie around the player. */
	public int showerMaxOrbs = 10;
	/** Orbs are counted within this many blocks of the player. */
	public int showerOrbRadius = 8;

	// ---- XP orders (BuyXpTask): hard limits so a typo cannot spend too much ----
	/** Refuse an order whose price per bottle is above this. */
	/** The chest where leftovers are stored and taken from (/donutauto stash set). */
	public Loc stashChest;
	public int maxBookPrice = 6000;
	public int maxBottlePrice = 5000;
	/** Refuse an order whose total (with 2% tax) is above this. */
	public long maxOrderSpend = 1_000_000;
	/** How long to wait for an order to be filled before the task stops (the order stays open). */
	public int xpOrderWaitMinutes = 20;

	// ---- job list run by /donutauto start (see Jobs.java). Empty = only the heartbeat test. ----
	public List<String> jobs = new ArrayList<>();

	// ---- named places (/donutauto loc set <name>) ----
	public Map<String, Loc> locations = new LinkedHashMap<>();

	// ---- armor recipe: enchantments per piece, "id:level". ASSUMPTION, confirm with the owner. ----
	public Map<String, List<String>> recipe = defaultRecipe();
	public int shulkersPerSet = 27;

	// ---- alerts ----
	/** Optional Discord webhook URL. Empty = off. */
	public String discordWebhook = "";

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static Config instance;

	private static Map<String, List<String>> defaultRecipe() {
		Map<String, List<String>> m = new LinkedHashMap<>();
		m.put("helmet", new ArrayList<>(List.of("blast_protection:4", "unbreaking:3", "mending:1")));
		m.put("chestplate", new ArrayList<>(List.of("protection:4", "unbreaking:3", "mending:1")));
		m.put("leggings", new ArrayList<>(List.of("blast_protection:4", "unbreaking:3", "mending:1")));
		m.put("boots", new ArrayList<>(List.of("protection:4", "unbreaking:3", "mending:1")));
		return m;
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("donutauto.json");
	}

	public static Config get() {
		if (instance == null) reload();
		return instance;
	}

	public static void reload() {
		Config c = null;
		Path f = file();
		if (Files.exists(f)) {
			try (Reader r = Files.newBufferedReader(f)) {
				c = GSON.fromJson(r, Config.class);
			} catch (Exception e) {
				System.err.println("[DonutAuto] could not read config, using defaults: " + e);
			}
		}
		if (c == null) c = new Config();
		if (c.locations == null) c.locations = new LinkedHashMap<>();
		if (c.recipe == null) c.recipe = defaultRecipe();
		if (c.friends == null) c.friends = new ArrayList<>();
		if (c.alertWords == null) c.alertWords = new ArrayList<>();
		if (c.jobs == null) c.jobs = new ArrayList<>();
		if (c.anvilSpots == null) c.anvilSpots = new ArrayList<>();
		if (c.anvilKinds == null) c.anvilKinds = new ArrayList<>(List.of("anvil", "chipped_anvil"));
		c.anvilKinds.removeIf(k -> k == null || k.isBlank());
		instance = c;
		c.save(); // writes any new fields with their defaults
	}

	public void save() {
		try {
			Files.createDirectories(file().getParent());
			Files.writeString(file(), GSON.toJson(this));
		} catch (IOException e) {
			System.err.println("[DonutAuto] could not save config: " + e);
		}
	}
}
