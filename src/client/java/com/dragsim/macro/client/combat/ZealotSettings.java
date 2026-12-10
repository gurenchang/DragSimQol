package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.AtomicJsonFile;
import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.RotationMath;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Persistent settings for the Zealot Bot ({@code config/dragsimmacro-zealot.json}).
 *
 * Defaults are derived from real Dragon's Nest replay data (Flower of Truth in Slot 1 + AOTE in Slot 2):
 *   - Effective weapon range: 19.0 m (observed max 1st hit 19.5 m, miss travel 21.0 m)
 *   - Bounce cluster radius:   8.5 m (observed bounce hops up to 9.4 m, p90 7.5 m)
 *   - Aim tolerance:           7.0 deg (observed homing error median 3.7 deg, p90 7.6 deg)
 *   - Warp trigger distance:  17.0 m (observed pre-TP nearest Zealot median 18.9 m)
 *   - Turn speed (30° ref):  220.0 deg/s (minimum-jerk scales up to 2.5x on large flicks)
 */
public final class ZealotSettings {
	public static final int SCHEMA_VERSION = 1;
	public static final int MIN_SLOT = 1;
	public static final int MAX_SLOT = 9;
	public static final double MIN_SCAN_RANGE = 20.0;
	public static final double MAX_SCAN_RANGE = 80.0;
	public static final double DEFAULT_SCAN_RANGE = 56.0;
	public static final double MIN_Y_DIFF = 4.0;
	public static final double MAX_Y_DIFF = 30.0;
	public static final double DEFAULT_MAX_Y_DIFF = 12.0;
	public static final double MIN_WEAPON_RANGE = 8.0;
	public static final double MAX_WEAPON_RANGE = 45.0;
	public static final double DEFAULT_WEAPON_RANGE = 19.0;
	public static final double MIN_BOW_RANGE = 12.0;
	public static final double MAX_BOW_RANGE = 48.0;
	public static final double DEFAULT_BOW_RANGE = 32.0;
	public static final long MIN_COOLDOWN_OVERRIDE_MS = 0L;
	public static final long MAX_COOLDOWN_OVERRIDE_MS = 3000L;
	public static final double MIN_CLUSTER_RADIUS = 3.0;
	public static final double MAX_CLUSTER_RADIUS = 14.0;
	public static final double DEFAULT_CLUSTER_RADIUS = 8.5;
	public static final double MIN_AIM_TOLERANCE_DEG = 2.0;
	public static final double MAX_AIM_TOLERANCE_DEG = 15.0;
	public static final double DEFAULT_AIM_TOLERANCE_DEG = 7.0;
	public static final double MIN_WARP_DISTANCE = 10.0;
	public static final double MAX_WARP_DISTANCE = 40.0;
	public static final double DEFAULT_WARP_DISTANCE = 17.0;
	public static final int MIN_WARP_CHAIN = 1;
	public static final int MAX_WARP_CHAIN = 4;
	public static final int DEFAULT_WARP_CHAIN = 2;
	public static final int MIN_MANA_RESERVE = 0;
	public static final int MAX_MANA_RESERVE = 500;
	public static final int DEFAULT_MANA_RESERVE = 100;
	public static final double MIN_TURN_SPEED_DPS = 80.0;
	public static final double MAX_TURN_SPEED_DPS = 540.0;
	public static final double DEFAULT_TURN_SPEED_DPS = 220.0;

	private final Path explicitPath;

	// Targets
	private boolean targetNormalZealot = true;
	private boolean targetBruiser = false;
	private boolean targetSpecialZealot = true;
	private double scanRange = DEFAULT_SCAN_RANGE;
	private double maxYDiff = DEFAULT_MAX_Y_DIFF;

	// Main weapon (default Slot 1; supports Right-Click Ability like FoT and Left-Click Shortbow like Death Bow)
	private ZealotWeaponMode weaponMode = ZealotWeaponMode.AUTO;
	private int weaponSlot = 1;
	private double weaponRange = DEFAULT_WEAPON_RANGE;
	private double bowRange = DEFAULT_BOW_RANGE;
	/** 0 = read cooldown from item lore automatically (FoT fallback 1000 ms, Death Bow fallback 250 ms). */
	private long weaponCooldownOverrideMs = 0L;
	private double clusterRadius = DEFAULT_CLUSTER_RADIUS;
	private double aimToleranceDeg = DEFAULT_AIM_TOLERANCE_DEG;
	private boolean meleeWeave = true;

	// Teleport sword (default Slot 2)
	private boolean autoWarp = true;
	private int warpSlot = 2;
	private double warpMinDistance = DEFAULT_WARP_DISTANCE;
	private int warpMaxChained = DEFAULT_WARP_CHAIN;
	private int minManaForWarp = DEFAULT_MANA_RESERVE;

	// Movement, aim & visuals
	private boolean roamWhenEmpty = true;
	private double turnSpeedDps = DEFAULT_TURN_SPEED_DPS;
	private boolean mouseSteps = true;
	private boolean espEnabled = true;
	private boolean hudEnabled = true;
	private boolean showPathVisualizer = true;

	public ZealotSettings() {
		this(null);
	}

	public ZealotSettings(Path explicitPath) {
		this.explicitPath = explicitPath;
	}

	private Path filePath() {
		return explicitPath != null
				? explicitPath
				: FabricLoader.getInstance().getConfigDir().resolve("dragsimmacro-zealot.json");
	}

	// ---- getters ----

	public boolean isTargetNormalZealot() { return targetNormalZealot; }
	public boolean isTargetBruiser() { return targetBruiser; }
	public boolean isTargetSpecialZealot() { return targetSpecialZealot; }
	public double getScanRange() { return scanRange; }
	public double getMaxYDiff() { return maxYDiff; }
	public ZealotWeaponMode getWeaponMode() { return weaponMode; }
	public int getWeaponSlot() { return weaponSlot; }
	public double getWeaponRange() { return weaponRange; }
	public double getBowRange() { return bowRange; }
	public long getWeaponCooldownOverrideMs() { return weaponCooldownOverrideMs; }
	public double getClusterRadius() { return clusterRadius; }
	public double getAimToleranceDeg() { return aimToleranceDeg; }
	public boolean isMeleeWeave() { return meleeWeave; }
	public boolean isAutoWarp() { return autoWarp; }
	public int getWarpSlot() { return warpSlot; }
	public double getWarpMinDistance() { return warpMinDistance; }
	public int getWarpMaxChained() { return warpMaxChained; }
	public int getMinManaForWarp() { return minManaForWarp; }
	public boolean isRoamWhenEmpty() { return roamWhenEmpty; }
	public double getTurnSpeedDps() { return turnSpeedDps; }
	public boolean isMouseSteps() { return mouseSteps; }
	public boolean isEspEnabled() { return espEnabled; }
	public boolean isHudEnabled() { return hudEnabled; }
	public boolean isShowPathVisualizer() { return showPathVisualizer; }

	public boolean isTargetEnabled(ZealotType type) {
		if (type == null) return false;
		return switch (type) {
			case NORMAL -> targetNormalZealot;
			case BRUISER -> targetBruiser;
			case SPECIAL -> targetSpecialZealot;
		};
	}

	// ---- rollback-safe setters ----

	public boolean setTargetNormalZealot(boolean v) {
		boolean prev = targetNormalZealot;
		return persist(() -> targetNormalZealot = v, () -> targetNormalZealot = prev);
	}

	public boolean setTargetBruiser(boolean v) {
		boolean prev = targetBruiser;
		return persist(() -> targetBruiser = v, () -> targetBruiser = prev);
	}

	public boolean setTargetSpecialZealot(boolean v) {
		boolean prev = targetSpecialZealot;
		return persist(() -> targetSpecialZealot = v, () -> targetSpecialZealot = prev);
	}

	public boolean setScanRange(double v) {
		double clamped = clampDouble(v, MIN_SCAN_RANGE, MAX_SCAN_RANGE, DEFAULT_SCAN_RANGE);
		double prev = scanRange;
		return persist(() -> scanRange = clamped, () -> scanRange = prev);
	}

	public boolean setMaxYDiff(double v) {
		double clamped = clampDouble(v, MIN_Y_DIFF, MAX_Y_DIFF, DEFAULT_MAX_Y_DIFF);
		double prev = maxYDiff;
		return persist(() -> maxYDiff = clamped, () -> maxYDiff = prev);
	}

	public boolean setWeaponMode(ZealotWeaponMode v) {
		ZealotWeaponMode next = v != null ? v : ZealotWeaponMode.AUTO;
		ZealotWeaponMode prev = weaponMode;
		return persist(() -> weaponMode = next, () -> weaponMode = prev);
	}

	public boolean setWeaponSlot(int v) {
		int clamped = clampInt(v, MIN_SLOT, MAX_SLOT);
		int prev = weaponSlot;
		return persist(() -> weaponSlot = clamped, () -> weaponSlot = prev);
	}

	public boolean setWeaponRange(double v) {
		double clamped = clampDouble(v, MIN_WEAPON_RANGE, MAX_WEAPON_RANGE, DEFAULT_WEAPON_RANGE);
		double prev = weaponRange;
		return persist(() -> weaponRange = clamped, () -> weaponRange = prev);
	}

	public boolean setBowRange(double v) {
		double clamped = clampDouble(v, MIN_BOW_RANGE, MAX_BOW_RANGE, DEFAULT_BOW_RANGE);
		double prev = bowRange;
		return persist(() -> bowRange = clamped, () -> bowRange = prev);
	}

	public boolean setWeaponCooldownOverrideMs(long v) {
		long clamped = Math.max(MIN_COOLDOWN_OVERRIDE_MS, Math.min(MAX_COOLDOWN_OVERRIDE_MS, v));
		long prev = weaponCooldownOverrideMs;
		return persist(() -> weaponCooldownOverrideMs = clamped, () -> weaponCooldownOverrideMs = prev);
	}

	public boolean setClusterRadius(double v) {
		double clamped = clampDouble(v, MIN_CLUSTER_RADIUS, MAX_CLUSTER_RADIUS, DEFAULT_CLUSTER_RADIUS);
		double prev = clusterRadius;
		return persist(() -> clusterRadius = clamped, () -> clusterRadius = prev);
	}

	public boolean setAimToleranceDeg(double v) {
		double clamped = clampDouble(v, MIN_AIM_TOLERANCE_DEG, MAX_AIM_TOLERANCE_DEG, DEFAULT_AIM_TOLERANCE_DEG);
		double prev = aimToleranceDeg;
		return persist(() -> aimToleranceDeg = clamped, () -> aimToleranceDeg = prev);
	}

	public boolean setMeleeWeave(boolean v) {
		boolean prev = meleeWeave;
		return persist(() -> meleeWeave = v, () -> meleeWeave = prev);
	}

	public boolean setAutoWarp(boolean v) {
		boolean prev = autoWarp;
		return persist(() -> autoWarp = v, () -> autoWarp = prev);
	}

	public boolean setWarpSlot(int v) {
		int clamped = clampInt(v, MIN_SLOT, MAX_SLOT);
		int prev = warpSlot;
		return persist(() -> warpSlot = clamped, () -> warpSlot = prev);
	}

	public boolean setWarpMinDistance(double v) {
		double clamped = clampDouble(v, MIN_WARP_DISTANCE, MAX_WARP_DISTANCE, DEFAULT_WARP_DISTANCE);
		double prev = warpMinDistance;
		return persist(() -> warpMinDistance = clamped, () -> warpMinDistance = prev);
	}

	public boolean setWarpMaxChained(int v) {
		int clamped = clampInt(v, MIN_WARP_CHAIN, MAX_WARP_CHAIN);
		int prev = warpMaxChained;
		return persist(() -> warpMaxChained = clamped, () -> warpMaxChained = prev);
	}

	public boolean setMinManaForWarp(int v) {
		int clamped = clampInt(v, MIN_MANA_RESERVE, MAX_MANA_RESERVE);
		int prev = minManaForWarp;
		return persist(() -> minManaForWarp = clamped, () -> minManaForWarp = prev);
	}

	public boolean setRoamWhenEmpty(boolean v) {
		boolean prev = roamWhenEmpty;
		return persist(() -> roamWhenEmpty = v, () -> roamWhenEmpty = prev);
	}

	public boolean setTurnSpeedDps(double v) {
		double clamped = clampDouble(v, MIN_TURN_SPEED_DPS, MAX_TURN_SPEED_DPS, DEFAULT_TURN_SPEED_DPS);
		double prev = turnSpeedDps;
		return persist(() -> turnSpeedDps = clamped, () -> turnSpeedDps = prev);
	}

	public boolean setMouseSteps(boolean v) {
		boolean prev = mouseSteps;
		return persist(() -> mouseSteps = v, () -> mouseSteps = prev);
	}

	public boolean setEspEnabled(boolean v) {
		boolean prev = espEnabled;
		return persist(() -> espEnabled = v, () -> espEnabled = prev);
	}

	public boolean setHudEnabled(boolean v) {
		boolean prev = hudEnabled;
		return persist(() -> hudEnabled = v, () -> hudEnabled = prev);
	}

	public boolean setShowPathVisualizer(boolean v) {
		boolean prev = showPathVisualizer;
		return persist(() -> showPathVisualizer = v, () -> showPathVisualizer = prev);
	}

	private synchronized boolean persist(Runnable apply, Runnable revert) {
		apply.run();
		if (save()) {
			return true;
		}
		revert.run();
		return false;
	}

	// ---- persistence ----

	public synchronized void load() {
		Path path = filePath();
		if (!Files.exists(path)) {
			return;
		}
		try {
			parse(Files.readString(path, StandardCharsets.UTF_8));
		} catch (Exception e) {
			MacroLogger.get().log("ZEALOT_SETTINGS_LOAD_FAILED " + e.getMessage());
		}
	}

	synchronized void parse(String raw) {
		JsonElement parsed = JsonParser.parseString(raw);
		if (!parsed.isJsonObject()) {
			throw new IllegalArgumentException("Expected JSON object");
		}
		JsonObject o = parsed.getAsJsonObject();
		int schema = readInt(o, "schemaVersion", SCHEMA_VERSION);
		if (schema != SCHEMA_VERSION) {
			throw new IllegalArgumentException("Unsupported schemaVersion " + schema);
		}
		targetNormalZealot = readBool(o, "targetNormalZealot", true);
		targetBruiser = readBool(o, "targetBruiser", false);
		targetSpecialZealot = readBool(o, "targetSpecialZealot", true);
		scanRange = clampDouble(readDouble(o, "scanRange", DEFAULT_SCAN_RANGE), MIN_SCAN_RANGE, MAX_SCAN_RANGE, DEFAULT_SCAN_RANGE);
		maxYDiff = clampDouble(readDouble(o, "maxYDiff", DEFAULT_MAX_Y_DIFF), MIN_Y_DIFF, MAX_Y_DIFF, DEFAULT_MAX_Y_DIFF);
		weaponMode = ZealotWeaponMode.fromConfig(readString(o, "weaponMode", ZealotWeaponMode.AUTO.name()));
		weaponSlot = clampInt(readInt(o, "weaponSlot", 1), MIN_SLOT, MAX_SLOT);
		weaponRange = clampDouble(readDouble(o, "weaponRange", DEFAULT_WEAPON_RANGE), MIN_WEAPON_RANGE, MAX_WEAPON_RANGE, DEFAULT_WEAPON_RANGE);
		bowRange = clampDouble(readDouble(o, "bowRange", DEFAULT_BOW_RANGE), MIN_BOW_RANGE, MAX_BOW_RANGE, DEFAULT_BOW_RANGE);
		weaponCooldownOverrideMs = Math.max(MIN_COOLDOWN_OVERRIDE_MS,
				Math.min(MAX_COOLDOWN_OVERRIDE_MS, readLong(o, "weaponCooldownOverrideMs", 0L)));
		clusterRadius = clampDouble(readDouble(o, "clusterRadius", DEFAULT_CLUSTER_RADIUS), MIN_CLUSTER_RADIUS, MAX_CLUSTER_RADIUS, DEFAULT_CLUSTER_RADIUS);
		aimToleranceDeg = clampDouble(readDouble(o, "aimToleranceDeg", DEFAULT_AIM_TOLERANCE_DEG), MIN_AIM_TOLERANCE_DEG, MAX_AIM_TOLERANCE_DEG, DEFAULT_AIM_TOLERANCE_DEG);
		meleeWeave = readBool(o, "meleeWeave", true);
		autoWarp = readBool(o, "autoWarp", true);
		warpSlot = clampInt(readInt(o, "warpSlot", 2), MIN_SLOT, MAX_SLOT);
		warpMinDistance = clampDouble(readDouble(o, "warpMinDistance", DEFAULT_WARP_DISTANCE), MIN_WARP_DISTANCE, MAX_WARP_DISTANCE, DEFAULT_WARP_DISTANCE);
		warpMaxChained = clampInt(readInt(o, "warpMaxChained", DEFAULT_WARP_CHAIN), MIN_WARP_CHAIN, MAX_WARP_CHAIN);
		minManaForWarp = clampInt(readInt(o, "minManaForWarp", DEFAULT_MANA_RESERVE), MIN_MANA_RESERVE, MAX_MANA_RESERVE);
		roamWhenEmpty = readBool(o, "roamWhenEmpty", true);
		turnSpeedDps = clampDouble(readDouble(o, "turnSpeedDps", DEFAULT_TURN_SPEED_DPS), MIN_TURN_SPEED_DPS, MAX_TURN_SPEED_DPS, DEFAULT_TURN_SPEED_DPS);
		mouseSteps = readBool(o, "mouseSteps", true);
		espEnabled = readBool(o, "espEnabled", true);
		hudEnabled = readBool(o, "hudEnabled", true);
		showPathVisualizer = readBool(o, "showPathVisualizer", true);
	}

	public synchronized boolean save() {
		try {
			AtomicJsonFile.writeString(filePath(), serialize());
			return true;
		} catch (Exception e) {
			MacroLogger.get().log("ZEALOT_SETTINGS_SAVE_FAILED " + e.getMessage());
			return false;
		}
	}

	synchronized String serialize() {
		JsonObject o = new JsonObject();
		o.addProperty("schemaVersion", SCHEMA_VERSION);
		o.addProperty("targetNormalZealot", targetNormalZealot);
		o.addProperty("targetBruiser", targetBruiser);
		o.addProperty("targetSpecialZealot", targetSpecialZealot);
		o.addProperty("scanRange", scanRange);
		o.addProperty("maxYDiff", maxYDiff);
		o.addProperty("weaponMode", weaponMode.name());
		o.addProperty("weaponSlot", weaponSlot);
		o.addProperty("weaponRange", weaponRange);
		o.addProperty("bowRange", bowRange);
		o.addProperty("weaponCooldownOverrideMs", weaponCooldownOverrideMs);
		o.addProperty("clusterRadius", clusterRadius);
		o.addProperty("aimToleranceDeg", aimToleranceDeg);
		o.addProperty("meleeWeave", meleeWeave);
		o.addProperty("autoWarp", autoWarp);
		o.addProperty("warpSlot", warpSlot);
		o.addProperty("warpMinDistance", warpMinDistance);
		o.addProperty("warpMaxChained", warpMaxChained);
		o.addProperty("minManaForWarp", minManaForWarp);
		o.addProperty("roamWhenEmpty", roamWhenEmpty);
		o.addProperty("turnSpeedDps", turnSpeedDps);
		o.addProperty("mouseSteps", mouseSteps);
		o.addProperty("espEnabled", espEnabled);
		o.addProperty("hudEnabled", hudEnabled);
		o.addProperty("showPathVisualizer", showPathVisualizer);
		return AtomicJsonFile.GSON.toJson(o);
	}

	private static String readString(JsonObject o, String key, String fallback) {
		JsonElement el = o.get(key);
		return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString() ? el.getAsString() : fallback;
	}

	private static boolean readBool(JsonObject o, String key, boolean fallback) {
		JsonElement el = o.get(key);
		return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean() ? el.getAsBoolean() : fallback;
	}

	private static int readInt(JsonObject o, String key, int fallback) {
		JsonElement el = o.get(key);
		if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return fallback;
		try { return el.getAsInt(); } catch (Exception e) { return fallback; }
	}

	private static long readLong(JsonObject o, String key, long fallback) {
		JsonElement el = o.get(key);
		if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return fallback;
		try { return el.getAsLong(); } catch (Exception e) { return fallback; }
	}

	private static double readDouble(JsonObject o, String key, double fallback) {
		JsonElement el = o.get(key);
		if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return fallback;
		try { return el.getAsDouble(); } catch (Exception e) { return fallback; }
	}

	private static double clampDouble(double v, double min, double max, double fallback) {
		return Double.isFinite(v) ? RotationMath.clamp(v, min, max) : fallback;
	}

	private static int clampInt(int v, int min, int max) {
		return Math.max(min, Math.min(max, v));
	}
}
