package com.dragsim.macro.client.mining;

import com.dragsim.macro.client.core.AtomicJsonFile;
import com.dragsim.macro.client.core.MacroLogger;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import net.fabricmc.loader.api.FabricLoader;

public final class MiningBotSettings {
	public enum AimLeadMode { OFF, ADAPTIVE, FIXED, TICK }

	public static final double MIN_TURN_SPEED_DPS = 30.0;
	public static final double MAX_TURN_SPEED_DPS = 240.0;
	public static final double DEFAULT_TURN_SPEED_DPS = 120.0;
	public static final double MIN_DRIFT_AMOUNT = 0.0;
	public static final double MAX_DRIFT_AMOUNT = 0.03;
	public static final double DEFAULT_DRIFT_AMOUNT = 0.018;
	public static final boolean DEFAULT_AIM_DRIFT = true;
	public static final boolean DEFAULT_HAND_TREMOR = true;
	/** Degrees, standard deviation of the hand tremor while holding still. */
	public static final double DEFAULT_TREMOR_AMOUNT = 0.12;
	public static final long MIN_LEAD_MS = 0, MAX_LEAD_MS = 500, DEFAULT_MAX_LEAD_MS = 200;
	public static final long MIN_FIXED_BREAK_MS = 50, MAX_FIXED_BREAK_MS = 60000,
			DEFAULT_FIXED_BREAK_MS = 1000;
	public static final long MIN_FIXED_LEAD_MS = 0, MAX_FIXED_LEAD_MS = 500,
			DEFAULT_FIXED_LEAD_MS = 150;
	/** Tick mode: server ticks one block needs, and extra ticks held before switching. */
	public static final int MIN_BREAK_TICKS = 1, MAX_BREAK_TICKS = 100, DEFAULT_BREAK_TICKS = 4;
	public static final int MIN_TICK_MARGIN = 0, MAX_TICK_MARGIN = 10, DEFAULT_TICK_MARGIN = 1;
	public static final long MIN_TIMEOUT_MS = 1000, MAX_TIMEOUT_MS = 60000, DEFAULT_TIMEOUT_MS = 15000;

	private double turnSpeedDps = DEFAULT_TURN_SPEED_DPS;
	private boolean aimDrift = DEFAULT_AIM_DRIFT;
	private double driftAmount = DEFAULT_DRIFT_AMOUNT;
	private boolean handTremor = DEFAULT_HAND_TREMOR;
	private double tremorAmount = DEFAULT_TREMOR_AMOUNT;
	/** Round view changes to whole mouse counts (MiningBotMouseSteps). */
	private boolean mouseSteps = true;
	/** Land on the near side of the block at a random point (MiningBotLandingPoint). */
	private boolean naturalLanding = true;
	/** Sweep-direction habits when picking the next block (MiningBotTargetOrder). */
	private boolean targetHabits = true;
	/** Skip neighbours of a block that is still breaking; the area break may take them (MiningBotAreaAvoid). */
	private boolean areaBreakAvoid = true;
	private MiningBotTarget target = MiningBotTarget.OBSIDIAN;
	private AimLeadMode aimLeadMode = AimLeadMode.OFF;
	private long maxLeadMs = DEFAULT_MAX_LEAD_MS;
	private long fixedBreakMs = DEFAULT_FIXED_BREAK_MS;
	private long fixedLeadMs = DEFAULT_FIXED_LEAD_MS;
	private int breakTicks = DEFAULT_BREAK_TICKS;
	private int tickMargin = DEFAULT_TICK_MARGIN;
	private boolean miningTimeout = true;
	private long timeoutDurationMs = DEFAULT_TIMEOUT_MS;
	private boolean autoAbility = true;
	private boolean autoRefuel = true;
	private final Path fileOverride;
	private final Path legacyFileOverride;

	public MiningBotSettings() {
		this(null, null);
	}

	MiningBotSettings(Path fileOverride) {
		this(fileOverride, null);
	}

	MiningBotSettings(Path fileOverride, Path legacyFileOverride) {
		this.fileOverride = fileOverride;
		this.legacyFileOverride = legacyFileOverride;
	}

	public double getTurnSpeedDps() { return turnSpeedDps; }
	public MiningBotTarget getTarget() { return target; }
	public boolean isAimDriftEnabled() { return aimDrift; }
	public double getDriftAmount() { return driftAmount; }
	public boolean isHandTremorEnabled() { return handTremor; }
	public double getTremorAmount() { return tremorAmount; }
	public boolean isMouseStepsEnabled() { return mouseSteps; }
	public boolean isNaturalLandingEnabled() { return naturalLanding; }
	public boolean isTargetHabitsEnabled() { return targetHabits; }
	public boolean isAreaBreakAvoidEnabled() { return areaBreakAvoid; }
	public AimLeadMode getAimLeadMode() { return aimLeadMode; }
	public boolean isAimLeadEnabled() { return aimLeadMode != AimLeadMode.OFF; }
	public boolean isAdaptiveAimLeadEnabled() { return aimLeadMode == AimLeadMode.ADAPTIVE; }
	public long getMaxLeadMs() { return maxLeadMs; }
	public long getFixedBreakMs() { return fixedBreakMs; }
	public long getFixedLeadMs() { return fixedLeadMs; }
	public int getBreakTicks() { return breakTicks; }
	public int getTickMargin() { return tickMargin; }
	public boolean isMiningTimeoutEnabled() { return miningTimeout; }
	public long getTimeoutDurationMs() { return timeoutDurationMs; }
	public boolean isAutoAbilityEnabled() { return autoAbility; }
	public boolean isAutoRefuelEnabled() { return autoRefuel; }

	public boolean setAutoAbilityEnabled(boolean value) {
		boolean previous = autoAbility;
		return persistChange(() -> autoAbility = value, () -> autoAbility = previous);
	}

	public boolean setAutoRefuelEnabled(boolean value) {
		boolean previous = autoRefuel;
		return persistChange(() -> autoRefuel = value, () -> autoRefuel = previous);
	}

	public boolean setAimLeadMode(AimLeadMode value) {
		if (value == null) return false;
		AimLeadMode previous = aimLeadMode;
		return persistChange(() -> aimLeadMode = value, () -> aimLeadMode = previous);
	}

	/** Compatibility setter for commands and old callers. */
	public boolean setAdaptiveAimLeadEnabled(boolean value) {
		return setAimLeadMode(value ? AimLeadMode.ADAPTIVE : AimLeadMode.OFF);
	}

	public boolean setMaxLeadMs(long value) {
		long previous = maxLeadMs;
		return persistChange(() -> maxLeadMs = clampLead(value), () -> maxLeadMs = previous);
	}

	public boolean setFixedBreakMs(long value) {
		long previous = fixedBreakMs;
		return persistChange(() -> fixedBreakMs = clampFixedBreak(value), () -> fixedBreakMs = previous);
	}

	public boolean setBreakTicks(int value) {
		int previous = breakTicks;
		return persistChange(() -> breakTicks = clampBreakTicks(value), () -> breakTicks = previous);
	}

	public boolean setTickMargin(int value) {
		int previous = tickMargin;
		return persistChange(() -> tickMargin = clampTickMargin(value), () -> tickMargin = previous);
	}

	public boolean setFixedLeadMs(long value) {
		long previous = fixedLeadMs;
		return persistChange(() -> fixedLeadMs = clampFixedLead(value), () -> fixedLeadMs = previous);
	}

	public boolean setMiningTimeoutEnabled(boolean value) {
		boolean previous = miningTimeout;
		return persistChange(() -> miningTimeout = value, () -> miningTimeout = previous);
	}

	public boolean setTimeoutDurationMs(long value) {
		long previous = timeoutDurationMs;
		return persistChange(() -> timeoutDurationMs = clampTimeout(value), () -> timeoutDurationMs = previous);
	}

	public boolean setTurnSpeedDps(double value) {
		double previous = turnSpeedDps;
		return persistChange(() -> turnSpeedDps = clamp(value), () -> turnSpeedDps = previous);
	}

	public boolean reset() {
		double previous = turnSpeedDps;
		return persistChange(() -> turnSpeedDps = DEFAULT_TURN_SPEED_DPS, () -> turnSpeedDps = previous);
	}

	public boolean setAimDriftEnabled(boolean value) {
		boolean previous = aimDrift;
		return persistChange(() -> aimDrift = value, () -> aimDrift = previous);
	}

	public boolean setDriftAmount(double value) {
		double previous = driftAmount;
		return persistChange(() -> driftAmount = clampDrift(value), () -> driftAmount = previous);
	}

	public boolean setHandTremorEnabled(boolean value) {
		boolean previous = handTremor;
		return persistChange(() -> handTremor = value, () -> handTremor = previous);
	}

	public boolean setTremorAmount(double value) {
		double previous = tremorAmount;
		return persistChange(() -> tremorAmount = clampTremor(value), () -> tremorAmount = previous);
	}

	public boolean setMouseStepsEnabled(boolean value) {
		boolean previous = mouseSteps;
		return persistChange(() -> mouseSteps = value, () -> mouseSteps = previous);
	}

	public boolean setNaturalLandingEnabled(boolean value) {
		boolean previous = naturalLanding;
		return persistChange(() -> naturalLanding = value, () -> naturalLanding = previous);
	}

	public boolean setTargetHabitsEnabled(boolean value) {
		boolean previous = targetHabits;
		return persistChange(() -> targetHabits = value, () -> targetHabits = previous);
	}

	public boolean setAreaBreakAvoidEnabled(boolean value) {
		boolean previous = areaBreakAvoid;
		return persistChange(() -> areaBreakAvoid = value, () -> areaBreakAvoid = previous);
	}

	/** Changes only the target field and rolls it back if persistence fails. */
	public boolean setTarget(MiningBotTarget value) {
		if (value == null) return false;
		if (value == target) return true;
		MiningBotTarget previous = target;
		return persistChange(() -> target = value, () -> target = previous);
	}

	private boolean persistChange(Runnable apply, Runnable revert) {
		apply.run();
		if (save()) return true;
		revert.run();
		return false;
	}

	static double clamp(double value) {
		if (!Double.isFinite(value)) return DEFAULT_TURN_SPEED_DPS;
		return Math.max(MIN_TURN_SPEED_DPS, Math.min(MAX_TURN_SPEED_DPS, value));
	}

	static double clampDrift(double value) {
		if (!Double.isFinite(value)) return DEFAULT_DRIFT_AMOUNT;
		return Math.max(MIN_DRIFT_AMOUNT, Math.min(MAX_DRIFT_AMOUNT, value));
	}
	static double clampTremor(double value) {
		if (!Double.isFinite(value)) return DEFAULT_TREMOR_AMOUNT;
		return Math.max(0.0, Math.min(MiningBotHandTremor.MAX_AMOUNT_DEG, value));
	}
	static long clampLead(long value) { return Math.max(MIN_LEAD_MS, Math.min(MAX_LEAD_MS, value)); }
	static long clampFixedBreak(long value) {
		return Math.max(MIN_FIXED_BREAK_MS, Math.min(MAX_FIXED_BREAK_MS, value));
	}
	static long clampFixedLead(long value) {
		return Math.max(MIN_FIXED_LEAD_MS, Math.min(MAX_FIXED_LEAD_MS, value));
	}
	static int clampBreakTicks(int value) { return Math.max(MIN_BREAK_TICKS, Math.min(MAX_BREAK_TICKS, value)); }
	static int clampTickMargin(int value) { return Math.max(MIN_TICK_MARGIN, Math.min(MAX_TICK_MARGIN, value)); }
	static long clampTimeout(long value) { return Math.max(MIN_TIMEOUT_MS, Math.min(MAX_TIMEOUT_MS, value)); }

	public static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("dragsimmacro-miningbot.json");
	}

	public static Path legacyPath() {
		return FabricLoader.getInstance().getConfigDir().resolve("dragsimmacro-obsidian.json");
	}

	public boolean load() {
		Path path = storagePath();
		try {
			if (Files.exists(path)) {
				return parse(Files.readString(path, StandardCharsets.UTF_8));
			}
			Path legacy = legacyStoragePath();
			if (!Files.exists(legacy)) return true;
			if (!parse(Files.readString(legacy, StandardCharsets.UTF_8))) return false;
			if (!save()) {
				MacroLogger.get().log("MINING_BOT_SETTINGS_MIGRATION_FAILED source=" + legacy);
				return false;
			}
			MacroLogger.get().log("MINING_BOT_SETTINGS_MIGRATED source=" + legacy);
			return true;
		} catch (Exception e) {
			MacroLogger.get().log("MINING_BOT_SETTINGS_LOAD_FAILED " + e.getMessage());
			return false;
		}
	}

	boolean parse(String raw) {
		try {
			JsonElement parsed = JsonParser.parseString(raw);
			if (!parsed.isJsonObject()) return false;
			JsonObject json = parsed.getAsJsonObject();
			if (json.has("schemaVersion")) {
				JsonElement ver = json.get("schemaVersion");
				if (ver == null || !ver.isJsonPrimitive() || !ver.getAsJsonPrimitive().isNumber()
						|| ver.getAsInt() != 1) {
					return false;
				}
			}
			double parsedSpeed = clamp(readDouble(json, "turnSpeedDps", DEFAULT_TURN_SPEED_DPS));
			boolean parsedDrift = readBoolean(json, "aimDrift", DEFAULT_AIM_DRIFT);
			double parsedDriftAmount = clampDrift(readDouble(json, "driftAmount", DEFAULT_DRIFT_AMOUNT));
			boolean parsedTremor = readBoolean(json, "handTremor", DEFAULT_HAND_TREMOR);
			double parsedTremorAmount = clampTremor(readDouble(json, "tremorAmount", DEFAULT_TREMOR_AMOUNT));
			boolean parsedMouseSteps = readBoolean(json, "mouseSteps", true);
			boolean parsedLanding = readBoolean(json, "naturalLanding", true);
			boolean parsedHabits = readBoolean(json, "targetHabits", true);
			boolean parsedAreaAvoid = readBoolean(json, "areaBreakAvoid", true);
			MiningBotTarget parsedTarget = readTarget(json);
			AimLeadMode parsedAimLeadMode = readAimLeadMode(json);
			long parsedMaxLead = clampLead(readLong(json, "maxLeadMs", DEFAULT_MAX_LEAD_MS));
			long parsedFixedBreak = clampFixedBreak(readLong(json, "fixedBreakMs", DEFAULT_FIXED_BREAK_MS));
			long parsedFixedLead = clampFixedLead(readLong(json, "fixedLeadMs", DEFAULT_FIXED_LEAD_MS));
			int parsedBreakTicks = clampBreakTicks(readInt(json, "breakTicks", DEFAULT_BREAK_TICKS));
			int parsedTickMargin = clampTickMargin(readInt(json, "tickMargin", DEFAULT_TICK_MARGIN));
			boolean parsedTimeout = readBoolean(json, "miningTimeout", true);
			long parsedTimeoutDuration = clampTimeout(readLong(json, "timeoutDurationMs", DEFAULT_TIMEOUT_MS));
			boolean parsedAutoAbility = readBoolean(json, "autoAbility", true);
			boolean parsedAutoRefuel = readBoolean(json, "autoRefuel", true);

			aimLeadMode = parsedAimLeadMode;
			maxLeadMs = parsedMaxLead;
			fixedBreakMs = parsedFixedBreak;
			fixedLeadMs = parsedFixedLead;
			breakTicks = parsedBreakTicks;
			tickMargin = parsedTickMargin;
			miningTimeout = parsedTimeout;
			timeoutDurationMs = parsedTimeoutDuration;
			autoAbility = parsedAutoAbility;
			autoRefuel = parsedAutoRefuel;
			turnSpeedDps = parsedSpeed;
			aimDrift = parsedDrift;
			driftAmount = parsedDriftAmount;
			handTremor = parsedTremor;
			tremorAmount = parsedTremorAmount;
			mouseSteps = parsedMouseSteps;
			naturalLanding = parsedLanding;
			targetHabits = parsedHabits;
			areaBreakAvoid = parsedAreaAvoid;
			target = parsedTarget;
			return true;
		} catch (Exception e) {
			MacroLogger.get().log("MINING_BOT_SETTINGS_LOAD_FAILED " + e.getMessage());
			return false;
		}
	}

	private static boolean readBoolean(JsonObject json, String key, boolean fallback) {
		if (!json.has(key)) return fallback;
		JsonElement el = json.get(key);
		if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean()) {
			return el.getAsBoolean();
		}
		MacroLogger.get().log("MINING_BOT_SETTINGS_BAD_FIELD key=" + key);
		return fallback;
	}

	private static double readDouble(JsonObject json, String key, double fallback) {
		if (!json.has(key)) return fallback;
		JsonElement el = json.get(key);
		if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
			try {
				return el.getAsDouble();
			} catch (RuntimeException ignored) {
			}
		}
		MacroLogger.get().log("MINING_BOT_SETTINGS_BAD_FIELD key=" + key);
		return fallback;
	}

	private static long readLong(JsonObject json, String key, long fallback) {
		if (!json.has(key)) return fallback;
		JsonElement el = json.get(key);
		if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
			try {
				return el.getAsLong();
			} catch (RuntimeException ignored) {
			}
		}
		MacroLogger.get().log("MINING_BOT_SETTINGS_BAD_FIELD key=" + key);
		return fallback;
	}

	private static int readInt(JsonObject json, String key, int fallback) {
		if (!json.has(key)) return fallback;
		JsonElement el = json.get(key);
		if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
			try {
				return el.getAsInt();
			} catch (RuntimeException ignored) {
			}
		}
		MacroLogger.get().log("MINING_BOT_SETTINGS_BAD_FIELD key=" + key);
		return fallback;
	}

	private static MiningBotTarget readTarget(JsonObject json) {
		if (!json.has("targetBlock")) return MiningBotTarget.OBSIDIAN;
		JsonElement el = json.get("targetBlock");
		if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
			MiningBotTarget parsed = MiningBotTarget.fromConfig(el.getAsString());
			if (parsed != null) return parsed;
		}
		MacroLogger.get().log("MINING_BOT_SETTINGS_UNKNOWN_TARGET default=obsidian");
		return MiningBotTarget.OBSIDIAN;
	}

	private static AimLeadMode readAimLeadMode(JsonObject json) {
		if (json.has("aimLeadMode")) {
			JsonElement el = json.get("aimLeadMode");
			if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
				try {
					return AimLeadMode.valueOf(el.getAsString().trim().toUpperCase(Locale.ROOT));
				} catch (IllegalArgumentException ignored) {
				}
			}
			MacroLogger.get().log("MINING_BOT_SETTINGS_UNKNOWN_AIM_LEAD_MODE default=OFF");
			return AimLeadMode.OFF;
		}
		return readBoolean(json, "adaptiveAimLead", false) ? AimLeadMode.ADAPTIVE : AimLeadMode.OFF;
	}

	public boolean save() {
		try {
			JsonObject json = new JsonObject();
			json.addProperty("schemaVersion", 1);
			json.addProperty("turnSpeedDps", turnSpeedDps);
			json.addProperty("targetBlock", target.configValue());
			json.addProperty("aimDrift", aimDrift);
			json.addProperty("driftAmount", driftAmount);
			json.addProperty("handTremor", handTremor);
			json.addProperty("tremorAmount", tremorAmount);
			json.addProperty("mouseSteps", mouseSteps);
			json.addProperty("naturalLanding", naturalLanding);
			json.addProperty("targetHabits", targetHabits);
			json.addProperty("areaBreakAvoid", areaBreakAvoid);
			json.addProperty("aimLeadMode", aimLeadMode.name());
			// Kept for readers of the previous schema. New readers use aimLeadMode.
			json.addProperty("adaptiveAimLead", isAdaptiveAimLeadEnabled());
			json.addProperty("maxLeadMs", maxLeadMs);
			json.addProperty("fixedBreakMs", fixedBreakMs);
			json.addProperty("fixedLeadMs", fixedLeadMs);
			json.addProperty("breakTicks", breakTicks);
			json.addProperty("tickMargin", tickMargin);
			json.addProperty("miningTimeout", miningTimeout);
			json.addProperty("timeoutDurationMs", timeoutDurationMs);
			json.addProperty("autoAbility", autoAbility);
			json.addProperty("autoRefuel", autoRefuel);
			AtomicJsonFile.writeString(storagePath(), AtomicJsonFile.GSON.toJson(json));
			return true;
		} catch (Exception e) {
			MacroLogger.get().log("MINING_BOT_SETTINGS_SAVE_FAILED " + e.getMessage());
			return false;
		}
	}

	private Path storagePath() {
		return fileOverride != null ? fileOverride : path();
	}

	private Path legacyStoragePath() {
		return legacyFileOverride != null ? legacyFileOverride : legacyPath();
	}
}
