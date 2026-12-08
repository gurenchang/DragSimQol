package com.dragsim.macro.client.route;

import com.dragsim.macro.client.core.AtomicJsonFile;
import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.MiningRotationController;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import net.fabricmc.loader.api.FabricLoader;

/**
 * 採掘専用の永続設定。既存ルートのJSONとは別ファイル
 * {@code config/dragsimmacro-mining-settings.json} に保存する。
 * GUIとコマンドは同じgetter/setterを使う。戦闘のRotation設定とは分離する。
 *
 * 旋回はリニア(turnMode=LINEAR)。旧turnAccelerationDps2は読込互換のため
 * 保持・再保存するが、旋回計算には使わない。保存済みの速度値は黙って上書きしない。
 */
public final class RouteWalkerSettings {
	public enum RouteMovementMode {
		AUTO_TURN, WASD_ONLY
	}

	public static final int SCHEMA_VERSION = 1;
	public static final String TURN_MODE = "LINEAR";

	public static final double MIN_TURN_SPEED_DPS = MiningRotationController.MIN_SPEED_DPS;
	public static final double MAX_TURN_SPEED_DPS = MiningRotationController.MAX_SPEED_DPS;
	public static final double DEFAULT_TURN_SPEED_DPS = MiningRotationController.DEFAULT_SPEED_DPS;

	/** 旧形式の読込互換用。旋回には使わない。 */
	public static final double MIN_TURN_ACCEL_DPS2 = 60.0;
	public static final double MAX_TURN_ACCEL_DPS2 = 720.0;
	public static final double DEFAULT_TURN_ACCEL_DPS2 = 240.0;

	public static final boolean DEFAULT_SHOW_ROUTE = true;
	public static final boolean DEFAULT_DEVIATION_CHECK = true;
	public static final RouteMovementMode DEFAULT_ROUTE_MOVEMENT_MODE = RouteMovementMode.AUTO_TURN;

	/** Optional explicit path for testing; null resolves via FabricLoader lazily. */
	private final Path filePath;

	private double turnSpeedDps = DEFAULT_TURN_SPEED_DPS;
	private double legacyTurnAccelDps2 = DEFAULT_TURN_ACCEL_DPS2;
	private boolean showRoute = DEFAULT_SHOW_ROUTE;
	private boolean deviationCheck = DEFAULT_DEVIATION_CHECK;
	private RouteMovementMode routeMovementMode = DEFAULT_ROUTE_MOVEMENT_MODE;

	public RouteWalkerSettings() {
		this(null);
	}

	public RouteWalkerSettings(Path filePath) {
		this.filePath = filePath;
	}

	public double getTurnSpeedDps() {
		return clampSpeed(turnSpeedDps);
	}

	public boolean isShowRoute() {
		return showRoute;
	}

	public boolean isDeviationCheck() {
		return deviationCheck;
	}

	public RouteMovementMode getRouteMovementMode() {
		return routeMovementMode;
	}

	public boolean isWASDMovement() {
		return routeMovementMode == RouteMovementMode.WASD_ONLY;
	}

	private boolean saveOrRollback(Runnable rollback) {
		if (save()) {
			return true;
		}
		rollback.run();
		return false;
	}

	public boolean setRouteMovementMode(RouteMovementMode value) {
		RouteMovementMode previous = routeMovementMode;
		routeMovementMode = value == null ? DEFAULT_ROUTE_MOVEMENT_MODE : value;
		return saveOrRollback(() -> routeMovementMode = previous);
	}

	public boolean setWASDMovement(boolean value) {
		return setRouteMovementMode(value ? RouteMovementMode.WASD_ONLY : RouteMovementMode.AUTO_TURN);
	}

	public boolean setTurnSpeedDps(double value) {
		double previous = turnSpeedDps;
		turnSpeedDps = clampSpeed(value);
		return saveOrRollback(() -> turnSpeedDps = previous);
	}

	/** 速度を既定値(120)へ戻す。 */
	public boolean resetTurnSpeed() {
		return setTurnSpeedDps(DEFAULT_TURN_SPEED_DPS);
	}

	public boolean setShowRoute(boolean value) {
		boolean previous = showRoute;
		showRoute = value;
		return saveOrRollback(() -> showRoute = previous);
	}

	public boolean setDeviationCheck(boolean value) {
		boolean previous = deviationCheck;
		deviationCheck = value;
		return saveOrRollback(() -> deviationCheck = previous);
	}

	public static double clampSpeed(double value) {
		return MiningRotationController.clampSpeed(value);
	}

	/** 旧加速度値の読込正規化(互換用。旋回計算には使わない)。 */
	static double sanitizeLegacyAccel(double value) {
		if (!Double.isFinite(value)) {
			return DEFAULT_TURN_ACCEL_DPS2;
		}
		return Math.max(MIN_TURN_ACCEL_DPS2, Math.min(MAX_TURN_ACCEL_DPS2, value));
	}

	public static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("dragsimmacro-mining-settings.json");
	}

	private Path resolvedPath() {
		return filePath != null ? filePath : path();
	}

	/** 読込失敗時は初期値のまま(falseを返す)。壊れた原本を上書きしない。 */
	public boolean load() {
		Path file = resolvedPath();
		if (!Files.exists(file)) {
			return true;
		}
		String raw;
		try {
			raw = Files.readString(file, StandardCharsets.UTF_8);
		} catch (IOException e) {
			MacroLogger.get().log("MINING_SETTINGS_LOAD_FAILED read failed: " + e.getMessage());
			return false;
		}
		return parse(raw);
	}

	/**
	 * JSON文字列の適用(ファイルI/Oなし。単体テスト可能)。
	 * 保存済みspeedは維持し、新規・欠落・壊れた個別フィールドのみ既定値へフォールバックする。
	 * 旧turnAccelerationDps2は読める限り保持するが使わない。
	 */
	boolean parse(String raw) {
		try {
			JsonElement root = JsonParser.parseString(raw);
			if (!root.isJsonObject()) {
				throw new IllegalArgumentException("root is not an object");
			}
			JsonObject obj = root.getAsJsonObject();
			int schema = readInt(obj, "schemaVersion", -1);
			if (schema != SCHEMA_VERSION) {
				throw new IllegalArgumentException("unknown schemaVersion: " + schema);
			}
			turnSpeedDps = clampSpeed(readDouble(obj, "turnSpeedDps", DEFAULT_TURN_SPEED_DPS));
			legacyTurnAccelDps2 = sanitizeLegacyAccel(
					readDouble(obj, "turnAccelerationDps2", DEFAULT_TURN_ACCEL_DPS2));
			showRoute = readBoolean(obj, "showRoute", DEFAULT_SHOW_ROUTE);
			deviationCheck = readBoolean(obj, "deviationCheck", DEFAULT_DEVIATION_CHECK);
			routeMovementMode = readMovementMode(obj);
			return true;
		} catch (Exception e) {
			MacroLogger.get().log("MINING_SETTINGS_LOAD_FAILED invalid data: " + e.getMessage());
			resetDefaults();
			return false;
		}
	}

	private void resetDefaults() {
		turnSpeedDps = DEFAULT_TURN_SPEED_DPS;
		legacyTurnAccelDps2 = DEFAULT_TURN_ACCEL_DPS2;
		showRoute = DEFAULT_SHOW_ROUTE;
		deviationCheck = DEFAULT_DEVIATION_CHECK;
		routeMovementMode = DEFAULT_ROUTE_MOVEMENT_MODE;
	}

	private static int readInt(JsonObject obj, String key, int fallback) {
		JsonElement el = obj.get(key);
		if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
			return fallback;
		}
		try {
			return el.getAsInt();
		} catch (Exception e) {
			return fallback;
		}
	}

	private static double readDouble(JsonObject obj, String key, double fallback) {
		JsonElement el = obj.get(key);
		if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
			return fallback;
		}
		try {
			return el.getAsDouble();
		} catch (Exception e) {
			return fallback;
		}
	}

	private static boolean readBoolean(JsonObject obj, String key, boolean fallback) {
		JsonElement el = obj.get(key);
		if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
			return fallback;
		}
		try {
			return el.getAsBoolean();
		} catch (Exception e) {
			return fallback;
		}
	}

	private static RouteMovementMode readMovementMode(JsonObject obj) {
		JsonElement modeEl = obj.get("routeMovementMode");
		if (modeEl != null && modeEl.isJsonPrimitive() && modeEl.getAsJsonPrimitive().isString()) {
			String normalized = modeEl.getAsString().trim().toUpperCase(Locale.ROOT);
			try {
				return RouteMovementMode.valueOf(normalized);
			} catch (IllegalArgumentException ignored) {
				// Fall through to legacy flag or default.
			}
		}
		if (obj.has("wasdMovement")) {
			return readBoolean(obj, "wasdMovement", false)
					? RouteMovementMode.WASD_ONLY : DEFAULT_ROUTE_MOVEMENT_MODE;
		}
		return DEFAULT_ROUTE_MOVEMENT_MODE;
	}

	/** テスト用の旧加速度値の参照(旋回には使わない)。 */
	double legacyAccelForTest() {
		return legacyTurnAccelDps2;
	}

	/** 保存失敗時はfalseを返し、ログに残す(メモリ上の値は維持する)。 */
	public boolean save() {
		try {
			JsonObject obj = new JsonObject();
			obj.addProperty("schemaVersion", SCHEMA_VERSION);
			obj.addProperty("turnSpeedDps", getTurnSpeedDps());
			obj.addProperty("turnAccelerationDps2", legacyTurnAccelDps2);
			obj.addProperty("showRoute", showRoute);
			obj.addProperty("deviationCheck", deviationCheck);
			obj.addProperty("routeMovementMode", routeMovementMode.name());
			AtomicJsonFile.writeString(resolvedPath(), AtomicJsonFile.GSON.toJson(obj));
			return true;
		} catch (Exception e) {
			MacroLogger.get().log("MINING_SETTINGS_SAVE_FAILED " + e.getMessage());
			return false;
		}
	}
}
