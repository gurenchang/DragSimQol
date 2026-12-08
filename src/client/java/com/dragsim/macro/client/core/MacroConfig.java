package com.dragsim.macro.client.core;

import com.dragsim.macro.client.combat.AutoClickerSchedule;
import com.dragsim.macro.client.render.EspMode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Persistent global client config ({@code config/dragsimmacro.json}).
 *
 * Holds client-wide QoL, Visuals, Cosmetics, Stealth, Alerts, Auto Clicker, and Bonemerang settings.
 * Per-macro settings live in their own files:
 *   - Mining Bot:   {@code dragsimmacro-miningbot.json}
 *   - Route Walker: {@code dragsimmacro-mining-settings.json}
 *   - Zealot Bot:   {@code dragsimmacro-zealot.json}
 */
public final class MacroConfig {
	private static MacroConfig instance;

	// ==== Display / QoL ====
	public String espMode = "NORMAL";
	public boolean specialEspHighlight = true;
	/** Client-only lightmap boost; default OFF and independent from macro state. */
	public boolean fullbrightEnabled = false;
	/** Hide the small block-texture particles that fly off while you hit a block. Client-only; also in recording mode. */
	public boolean hideBlockHitParticles = false;
	/** Hide the burst of block-texture particles when a block breaks. Client-only; also in recording mode. */
	public boolean hideBlockBreakParticles = false;
	/** Keep a block break going when the server rewrites the held tool in place. See BreakResetFix. */
	public boolean breakResetFix = true;
	/** Manual macro stop: the view turn slows to a halt instead of freezing. See StopInertia. */
	public boolean stopInertia = true;

	// ==== Auto Clicker (GUI only; see AutoClicker) ====
	public boolean autoClickerEnabled = false;
	public double autoClickerMinCps = 9.0;
	public double autoClickerMaxCps = 13.0;
	public boolean autoClickerBreakBlocks = true;

	// ==== Bonemerang Throw (key only; see BonemerangThrow) ====
	public int bonemerangReturnSlot = 1;
	public int bonemerangThrowIntervalTicks = 1;

	// ==== Theme / Visuals / Cosmetics / HUD ====
	public String themeAccent = "PURPLE";
	public boolean targetBlockHighlight = true;
	public boolean dragonSpawnTimer = true;
	public boolean dragonSpawnMarker = true;
	public boolean amethystWaypoint = true;
	public boolean cryingObsidianWaypoint = true;
	public String cosmeticCape = "OFF";
	public boolean cosmeticChinaHat = false;
	public boolean miningBotHud = true;
	public boolean toastNotifications = true;
	public boolean chatNotifications = true;
	public boolean alertScreenFlash = true;
	public boolean stealthMode = false;
	public boolean stealthDesktopAlerts = true;

	// ==== Desktop alerts ====
	public boolean alertNearbyPlayer = true;
	public double alertRadius = 20.0;
	public boolean alertMention = true;
	public boolean alertRotation = true;
	public double alertRotationThreshold = 10.0;
	public boolean alertTeleport = true;
	public double alertTeleportThreshold = 2.0;
	public boolean alertHeldSlot = true;
	public boolean alertHeldItem = true;
	public boolean alertKnockback = true;
	public boolean alertStaffCheck = true;
	public boolean alertNewEntity = true;
	public double alertNewEntityRadius = 16.0;
	public boolean alertItemDrop = true;
	public double alertItemDropRadius = 16.0;
	public boolean alertParticle = true;
	public boolean alertSound = true;
	public boolean alertMiningStall = true;
	public boolean alertBlockChange = true;
	public boolean alertEffect = true;
	public boolean alertDamage = true;
	public boolean alertWorldChange = true;
	public boolean alertMacroStopped = true;

	MacroConfig() {
	}

	private static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("dragsimmacro.json");
	}

	public static synchronized MacroConfig get() {
		if (instance == null) {
			load();
		}
		return instance;
	}

	public static synchronized void load() {
		Path path = path();
		boolean existed = Files.exists(path);
		boolean loaded = false;
		if (existed) {
			try {
				MacroConfig parsed = fromJson(Files.readString(path, StandardCharsets.UTF_8));
				if (parsed != null) {
					instance = parsed;
					loaded = true;
				}
			} catch (Exception e) {
				System.err.println("[DragsimMacro] config load failed (preserving existing file): " + e);
			}
		}
		if (!loaded) {
			instance = new MacroConfig();
			if (!existed) {
				save();
			}
		}
	}

	public static synchronized void save() {
		if (instance == null) {
			return;
		}
		try {
			saveTo(path(), instance);
		} catch (Exception e) {
			System.err.println("[DragsimMacro] config save failed: " + e);
		}
	}

	public static MacroConfig fromJson(String json) {
		return AtomicJsonFile.GSON.fromJson(json, MacroConfig.class);
	}

	public static String toJson(MacroConfig config) {
		return AtomicJsonFile.GSON.toJson(config);
	}

	public static void saveTo(Path target, MacroConfig config) throws IOException {
		AtomicJsonFile.writeString(target, toJson(config));
	}

	public EspMode getEspMode() {
		if (espMode == null || espMode.isEmpty()) return EspMode.OFF;
		try {
			return EspMode.valueOf(espMode);
		} catch (IllegalArgumentException e) {
			return "DEBUG".equalsIgnoreCase(espMode) ? EspMode.NORMAL : EspMode.OFF;
		}
	}

	public void setEspMode(EspMode mode) {
		espMode = (mode == null ? EspMode.OFF : mode).name();
		save();
	}

	// ==== Auto Clicker typed accessors ====

	public double getAutoClickerMinCps() {
		return Math.min(AutoClickerSchedule.clampCps(autoClickerMinCps), getAutoClickerMaxCps());
	}

	public double getAutoClickerMaxCps() {
		return AutoClickerSchedule.clampCps(autoClickerMaxCps);
	}

	public void setAutoClickerMinCps(double value) {
		autoClickerMinCps = AutoClickerSchedule.clampCps(value);
		autoClickerMaxCps = Math.max(getAutoClickerMaxCps(), autoClickerMinCps);
		save();
	}

	public void setAutoClickerMaxCps(double value) {
		autoClickerMaxCps = AutoClickerSchedule.clampCps(value);
		autoClickerMinCps = Math.min(AutoClickerSchedule.clampCps(autoClickerMinCps), autoClickerMaxCps);
		save();
	}

	// ==== Bonemerang Throw typed accessors ====

	public int getBonemerangReturnSlot() {
		return Math.max(1, Math.min(9, bonemerangReturnSlot));
	}

	public void setBonemerangReturnSlot(double value) {
		bonemerangReturnSlot = (int) Math.max(1, Math.min(9, Math.round(value)));
		save();
	}

	public int getBonemerangThrowIntervalTicks() {
		return Math.max(1, Math.min(10, bonemerangThrowIntervalTicks));
	}

	public void setBonemerangThrowIntervalTicks(double value) {
		bonemerangThrowIntervalTicks = (int) Math.max(1, Math.min(10, Math.round(value)));
		save();
	}
}
