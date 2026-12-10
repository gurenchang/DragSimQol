package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.alert.AlertMonitor;
import com.dragsim.macro.client.combat.WeaponLoreParser.AbilityInfo;
import com.dragsim.macro.client.combat.WeaponLoreParser.ManaReading;
import com.dragsim.macro.client.combat.ZealotInputSession.MoveWant;
import com.dragsim.macro.client.combat.ZealotPathfinder.PathSnapshot;
import com.dragsim.macro.client.combat.ZealotPathfinder.Point;
import com.dragsim.macro.client.combat.ZealotPathfinder.WarpPreview;
import com.dragsim.macro.client.combat.ZealotRoamer.Waypoint;
import com.dragsim.macro.client.combat.ZealotTarget.Candidate;
import com.dragsim.macro.client.combat.ZealotTargetSelector.Selection;
import com.dragsim.macro.client.combat.ZealotWarpPlan.Action;
import com.dragsim.macro.client.core.AutomationCoordinator;
import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.MacroNotifications;
import com.dragsim.macro.client.core.RotationMath;
import com.dragsim.macro.client.core.StopInertia;
import com.dragsim.macro.client.core.StopReasons;
import com.dragsim.macro.client.render.EspMode;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Replay-driven Zealot farming bot built for Slot 1 right-click weapons
 * (e.g. Flower of Truth: 1 s CT, 3-target homing bounce) + Slot 2 teleport swords (AOTE/AOTV).
 *
 * Packet discipline: Slot 1 right-click uses short humanized {@code keyUse} holds via
 * {@link ZealotInputSession}, Special Zealot melee and Slot 2 warps queue vanilla {@link KeyMapping#click}
 * on {@code START_CLIENT_TICK} before {@code handleKeybinds} runs. Zero raw packets are sent.
 */
public final class ZealotController {
	public enum State { IDLE, ROAMING, ENGAGING, WARPING, RECOVERING }

	private record PendingTarget(double x, double y, double z) {
	}

	/** Cooldown between warp bursts so mana and flow stay natural. */
	private static final long WARP_BURST_COOLDOWN_MS = 1_100L;
	/** Stuck detection: net displacement < 1.25 m over 850 ms, or sustained horizontal collision. */
	private static final long STUCK_WINDOW_MS = 850L;
	private static final double STUCK_MIN_MOVE = 1.25;
	private static final int COLLISION_STUCK_TICKS = 8;
	private static final double COLLISION_STUCK_MAX_MOVE = 1.1;
	/** Recovery duration long enough to clear a 5-block-wide obstacle (e.g. Golem statue). */
	private static final long RECOVERY_DURATION_MS = 950L;
	private static final long RECOVERY_MIN_MS = 350L;
	private static final double RECOVERY_CLEAR_DIST = 4.0;
	/** Give up on a target after staying in weapon range without killing it. */
	private static final long IN_RANGE_TIMEOUT_MS = 6_000L;
	private static final long SHORTBOW_IN_RANGE_TIMEOUT_MS = 4_500L;
	private static final long CHASE_TIMEOUT_MS = 12_000L;
	private static final long SPECIAL_TARGET_TIMEOUT_MS = 14_000L;
	/** Abandon non-Special Ability targets after 4 casts with 0 HP delta; Shortbow relies on in-range timeout. */
	private static final int MAX_UNDAMAGED_CASTS_NORMAL = 4;
	private static final long UNKILLABLE_CAST_SETTLE_MS = 650L;
	private static final long UNKILLABLE_IGNORE_MS = 5_000L;
	/** After 2 Death Bow shots on a Normal/Bruiser, briefly deprioritize it so we switch to the next live pack during ping delay. */
	static final int SHORTBOW_SOFT_SWITCH_SHOTS = 2;
	private static final long SHORTBOW_SOFT_SWITCH_MS = 650L;
	/** Ranged weapons stop closing at 9.5 m (FoT) or 14.0 m (Death Bow); melee weave to 2.6 m; Special to 2.2 m / 6.0 m. */
	private static final double NORMAL_APPROACH_STOP_DIST = 9.5;
	private static final double BOW_APPROACH_STOP_DIST = 14.0;
	private static final double SPECIAL_BOW_STOP_DIST = 6.0;
	private static final double MELEE_WEAVE_TRIGGER_DIST = 6.5;
	private static final double MELEE_WEAVE_STOP_DIST = 2.6;
	private static final double MELEE_WEAVE_RANGE = 3.6;
	private static final double MELEE_WEAVE_AIM_TOLERANCE_DEG = 14.0;
	private static final double SPECIAL_MELEE_STOP_DIST = 2.2;
	private static final double SPECIAL_MELEE_RANGE = 3.8;
	private static final double SPECIAL_MELEE_AIM_TOLERANCE_DEG = 12.0;
	/** Minimum cooldown between water-rescue AOTE bursts (ms). */
	private static final long WATER_RESCUE_COOLDOWN_MS = 650L;
	/** Only count a missing entity as a kill when its last known position was well within server tracking range. */
	private static final double KILL_CONFIRM_MAX_DIST = 28.0;
	private static final double BOW_KILL_CONFIRM_MAX_DIST = 48.0;
	/** Treat action-bar mana readings older than 10 s as stale. */
	private static final long MANA_STALE_MS = 10_000L;
	/** Refresh cached lore every 20 ticks (1 s) or immediately when the stack reference changes. */
	private static final int LORE_REFRESH_TICKS = 20;
	/** Passive ESP scan interval when the bot is idle (ticks). */
	private static final int IDLE_ESP_SCAN_TICKS = 5;
	/** Periodic 3D A* path refresh interval (ms). */
	private static final long PATH_REPLAN_INTERVAL_MS = 300L;

	private static volatile ZealotController instance;

	private final ZealotSettings settings = new ZealotSettings();
	private final ZealotTargetSelector selector = new ZealotTargetSelector();
	private final ZealotRoamer roamer = new ZealotRoamer();
	private final ZealotPathfinder pathfinder = new ZealotPathfinder();
	private final ZealotSteering steering = new ZealotSteering();
	private final ZealotWarpPlan warpPlan = new ZealotWarpPlan();
	private final ZealotWaterEscape waterEscape = new ZealotWaterEscape();
	private final ZealotAim aim = new ZealotAim();
	private final ZealotInputSession input = new ZealotInputSession();
	private final ZealotStats stats = new ZealotStats();
	private final Random random = new Random();

	private volatile boolean active;
	private volatile State state = State.IDLE;
	private volatile String stopReason = "-";
	private volatile List<Candidate> lastCandidates = List.of();
	private volatile Candidate currentTarget;

	// Session identity & mana freshness
	private Object sessionPlayer;
	private Object sessionLevel;
	private long sessionStartMs;
	private long lastManaUpdateMs = Long.MIN_VALUE;
	private boolean manaUnavailableLogged;
	private int idleScanTick;

	// Cached item lore (avoids regex parsing every tick)
	private ItemStack cachedWeaponStack;
	private AbilityInfo cachedWeaponInfo = new AbilityInfo(-1L, -1);
	private boolean cachedWeaponShortbow;
	private volatile boolean effectiveShortbowMode;
	private ItemStack cachedWarpStack;
	private AbilityInfo cachedWarpInfo = new AbilityInfo(-1L, -1);
	private int loreRefreshTick;

	// Weapon, hold-use, shortbow & target damage tracking
	private long lastCastMs;
	private long nextBowShotReadyMs;
	private long nextPreHoldLeadMs;
	private long useHoldUntilMs;
	private long nextSpecialMeleeReadyMs;
	private long lastWeaponCooldownMs = WeaponLoreParser.DEFAULT_WEAPON_COOLDOWN_MS;
	private int weaponManaCost = -1;
	private int warpManaCost = -1;
	private int targetId = -1;
	private long targetAcquiredAtMs;
	private long targetInRangeAtMs = -1L;
	private long firstCastOnTargetMs = -1L;
	private int targetInitialHp = -1;
	private boolean targetDamaged;
	private int castsOnCurrentTarget;
	private final Map<Integer, PendingTarget> pendingCastTargets = new HashMap<>();
	private long pendingCastAtMs;

	// Natural drifting cruise pitch (avoids fixed 3.0° spike)
	private double cruisePitchDeg = 3.0;
	private long nextCruisePitchChangeMs;

	// Scheduled START_CLIENT_TICK actions (executed before vanilla handleKeybinds)
	private int queuedSlot = -1;
	private boolean queuedUseClick;
	private boolean queuedAttackClick;
	private long lastWarpBurstEndMs;

	// Stuck & recovery tracking
	private double stuckRefX;
	private double stuckRefZ;
	private long stuckRefMs;
	private int horizCollisionTicks;
	private long recoveryStartedMs;
	private long recoveryUntilMs;
	private double recoveryStartX;
	private double recoveryStartZ;
	private double recoveryYaw;

	// Path replan tracking
	private long lastPathPlanMs;
	private double lastPathGoalX;
	private double lastPathGoalZ;

	public ZealotController() {
		instance = this;
		settings.load();
	}

	public static ZealotController get() { return instance; }
	public ZealotSettings getSettings() { return settings; }
	public ZealotStats getStats() { return stats; }
	public boolean isActive() { return active; }
	public State getState() { return state; }
	public String getStopReason() { return stopReason; }
	public List<Candidate> getLastCandidates() { return lastCandidates; }
	public Candidate getCurrentTarget() { return currentTarget; }
	public PathSnapshot getPathSnapshot() { return pathfinder.snapshot(); }
	public long getWeaponCooldownMs() { return lastWeaponCooldownMs; }
	public boolean isShortbowActive() { return effectiveShortbowMode; }
	public double activeWeaponRange() { return effectiveShortbowMode ? settings.getBowRange() : settings.getWeaponRange(); }

	public long msUntilNextCast(long nowMs) {
		return Math.max(0L, lastCastMs + lastWeaponCooldownMs - nowMs);
	}

	/** Keeps the client running in the background while Zealot Bot is active. */
	public static boolean shouldSuppressInactivePause(Minecraft mc) {
		ZealotController c = instance;
		return c != null && c.active && c.sessionAlive(mc);
	}

	public void toggle(Minecraft mc) {
		if (active) {
			stop(mc, "MANUAL_STOP");
		} else {
			start(mc);
		}
	}

	public boolean start(Minecraft mc) {
		if (active) return true;
		if (mc == null || mc.player == null || mc.level == null) {
			MacroNotifications.send(mc, "[DragSim] Zealot Bot cannot start — not in game");
			return false;
		}
		if (!mc.player.isAlive()) {
			MacroNotifications.send(mc, "[DragSim] Zealot Bot cannot start — player is dead");
			return false;
		}
		int wSlot = settings.getWeaponSlot() - 1;
		ItemStack weapon = mc.player.getInventory().getItem(wSlot);
		if (weapon == null || weapon.isEmpty()) {
			MacroNotifications.send(mc, "[DragSim] Zealot Bot cannot start — Slot "
					+ settings.getWeaponSlot() + " is empty");
			return false;
		}
		if (!AutomationCoordinator.tryAcquire(AutomationCoordinator.Owner.COMBAT)) {
			AutomationCoordinator.Owner owner = AutomationCoordinator.owner();
			MacroLogger.get().log("ZEALOT_START_REJECTED reason=" + owner);
			MacroNotifications.send(mc, "[DragSim] Cannot start Zealot Bot — "
					+ owner.displayName() + " is active");
			return false;
		}

		long now = MacroClock.nowMs();
		active = true;
		state = State.ROAMING;
		stopReason = "-";
		sessionPlayer = mc.player;
		sessionLevel = mc.level;
		sessionStartMs = now;
		manaUnavailableLogged = false;
		selector.reset();
		roamer.reset();
		pathfinder.clear();
		steering.reset();
		warpPlan.reset();
		waterEscape.reset();
		lastPathPlanMs = 0L;
		aim.syncTo(mc.player.getYRot(), mc.player.getXRot());
		stats.start(now);

		cachedWeaponStack = null;
		cachedWarpStack = null;
		loreRefreshTick = LORE_REFRESH_TICKS;
		refreshItemLore(mc.player, wSlot, settings.getWarpSlot() - 1);

		resetTargetTracking();
		pendingCastTargets.clear();
		lastCastMs = 0L;
		nextBowShotReadyMs = 0L;
		nextPreHoldLeadMs = rollPreHoldLeadMs();
		useHoldUntilMs = 0L;
		nextSpecialMeleeReadyMs = 0L;
		cruisePitchDeg = rollCruisePitch();
		nextCruisePitchChangeMs = now + 1_200L + random.nextInt(1_400);
		queuedSlot = wSlot;
		queuedUseClick = false;
		queuedAttackClick = false;
		lastWarpBurstEndMs = 0L;
		resetStuckBaseline(mc.player, now);
		recoveryUntilMs = 0L;

		if (settings.isAutoWarp() && settings.getWeaponSlot() == settings.getWarpSlot()) {
			MacroLogger.get().log("ZEALOT_WARN weaponSlot==warpSlot (" + settings.getWeaponSlot() + "), auto-warp disabled");
			MacroNotifications.send(mc, "[DragSim] Warning: Weapon & TP slot are both Slot "
					+ settings.getWeaponSlot() + " — auto-warp disabled");
		}
		String modeTag = effectiveShortbowMode ? "Death Bow" : "Ability";
		MacroLogger.get().log(String.format(Locale.ROOT,
				"ZEALOT_START mode=%s(%s) weaponSlot=%d warpSlot=%d cooldownMs=%d manaCost=%d range=%.1f autoWarp=%s",
				modeTag, settings.getWeaponMode().name(), settings.getWeaponSlot(), settings.getWarpSlot(),
				lastWeaponCooldownMs, weaponManaCost, activeWeaponRange(), settings.isAutoWarp()));
		MacroNotifications.send(mc, "[DragSim] Zealot Bot ON (" + modeTag + ") — Slot " + settings.getWeaponSlot()
				+ (settings.isAutoWarp() && settings.getWeaponSlot() != settings.getWarpSlot()
						? " + TP Slot " + settings.getWarpSlot() : ""));
		return true;
	}

	public void stop(Minecraft mc, String reason) {
		if (!active) return;
		long now = MacroClock.nowMs();
		active = false;
		state = State.IDLE;
		stopReason = reason == null ? "STOPPED" : reason;
		resetTargetTracking();
		pendingCastTargets.clear();
		queuedSlot = -1;
		queuedUseClick = false;
		queuedAttackClick = false;
		useHoldUntilMs = 0L;
		warpPlan.reset();
		waterEscape.reset();

		input.releaseAll(mc);
		pathfinder.clear();
		steering.reset();
		aim.reset();
		stats.stop(now);
		AutomationCoordinator.release(AutomationCoordinator.Owner.COMBAT);

		if ("MANUAL_STOP".equals(stopReason)) {
			StopInertia.onManualStop(mc);
		}
		MacroLogger.get().log(String.format(Locale.ROOT,
				"ZEALOT_STOP reason=%s kills=%d eyes=%d casts=%d warps=%d",
				stopReason, stats.kills(), stats.eyes(), stats.casts(), stats.warps()));
		if (!"SILENT".equals(stopReason)) {
			MacroNotifications.send(mc, "[DragSim] Zealot Bot OFF — " + StopReasons.display(stopReason));
		}
		AlertMonitor.onMacroStopped(mc, "Zealot Bot", stopReason, StopReasons.display(stopReason));
	}

	/** START_CLIENT_TICK: selects hotbar slot and queues vanilla clicks before handleKeybinds. */
	public void tickStart(Minecraft mc) {
		if (!active || mc == null || mc.player == null || mc.options == null) {
			queuedSlot = -1;
			queuedUseClick = false;
			queuedAttackClick = false;
			return;
		}
		if (mc.screen != null) {
			stop(mc, "GUI_OPENED");
			return;
		}
		if (queuedSlot >= 0 && queuedSlot < 9) {
			// Never carry a Slot 1 keyUse hold across a hotbar slot switch.
			input.setUseHeld(mc, false);
			mc.player.getInventory().setSelectedSlot(queuedSlot);
			queuedSlot = -1;
		}
		if (queuedUseClick) {
			queuedUseClick = false;
			InputConstants.Key useKey = KeyMappingHelper.getBoundKeyOf(mc.options.keyUse);
			if (useKey != null && useKey.getValue() >= 0) {
				KeyMapping.click(useKey);
			}
		}
		if (queuedAttackClick) {
			queuedAttackClick = false;
			InputConstants.Key attackKey = KeyMappingHelper.getBoundKeyOf(mc.options.keyAttack);
			if (attackKey != null && attackKey.getValue() >= 0) {
				KeyMapping.click(attackKey);
			}
		}
	}

	/** END_CLIENT_TICK: scans Zealots, updates target/aim/movement/cast/warp decisions. */
	public void tickEnd(Minecraft mc) {
		if (mc == null || mc.player == null || mc.level == null) {
			if (active) stop(mc, "WORLD_LOST");
			lastCandidates = List.of();
			currentTarget = null;
			return;
		}

		// Passive ESP scan even while idle (every 5 ticks, only when ESP is enabled).
		if (!active) {
			boolean espOn = MacroConfig.get().getEspMode() != EspMode.OFF && settings.isEspEnabled();
			if (espOn && ++idleScanTick >= IDLE_ESP_SCAN_TICKS) {
				idleScanTick = 0;
				lastCandidates = ZealotTarget.scan(mc, settings);
			} else if (!espOn && !lastCandidates.isEmpty()) {
				lastCandidates = List.of();
			}
			return;
		}

		String invalid = validateSession(mc);
		if (invalid != null) {
			stop(mc, invalid);
			return;
		}

		LocalPlayer player = mc.player;
		long now = MacroClock.nowMs();
		int weaponSlotIdx = settings.getWeaponSlot() - 1;
		int warpSlotIdx = settings.getWarpSlot() - 1;
		refreshItemLore(player, weaponSlotIdx, warpSlotIdx);
		checkManaAvailability(now);
		updateCruisePitch(now);

		// 1. Scan & select cluster-scored target (Shortbow uses arrow ballistics, 8-bounce clusters & bowRange)
		boolean shortbow = effectiveShortbowMode;
		double activeRange = activeWeaponRange();
		double activeClusterRadius = shortbow ? Math.max(settings.getClusterRadius(), 10.5) : settings.getClusterRadius();
		int maxBounceCluster = shortbow
				? ZealotTargetSelector.DEATH_BOW_MAX_BOUNCE_CLUSTER
				: ZealotTargetSelector.DEFAULT_MAX_BOUNCE_CLUSTER;
		List<Candidate> raw = ZealotTarget.scan(mc, settings, shortbow);
		Selection sel = selector.select(raw, player.getYRot(), targetId,
				activeRange, activeClusterRadius, maxBounceCluster, now);
		lastCandidates = Collections.unmodifiableList(sel.evaluated());
		Candidate target = sel.target();

		// Accurate kill confirmation: dead entity or vanished while well inside tracking range
		updatePendingKills(mc, player, now);

		// 2. Water escape (2-stage vertical UP -> horizontal dry-land AOTE + overhang breakout)
		// Runs before target timeout checks so swimming/rescuing doesn't spam target timeouts.
		boolean inWaterNow = isPlayerInWater(mc, player);
		if (waterEscape.isActive() || inWaterNow) {
			if (state == State.WARPING && warpPlan.isActive()) {
				warpPlan.reset();
			}
			currentTarget = target;
			tickWaterEscape(mc, player, target, weaponSlotIdx, warpSlotIdx, inWaterNow, now);
			return;
		}

		// Validate target lifetime & HP damage progress; if abandoned, re-select on the SAME tick
		if (target != null && updateTargetHealthAndTimeout(target, activeRange, shortbow, now)) {
			sel = selector.select(raw, player.getYRot(), -1,
					activeRange, activeClusterRadius, maxBounceCluster, now);
			lastCandidates = Collections.unmodifiableList(sel.evaluated());
			target = sel.target();
			if (target != null) {
				acquireTarget(target, activeRange, now);
			}
		} else if (target == null) {
			resetTargetTracking();
		}
		currentTarget = target;

		// 2b. Active warp sub-sequence takes priority over normal movement/casting
		if (state == State.WARPING) {
			input.setUseHeld(mc, false);
			tickWarping(mc, player, target, weaponSlotIdx, warpSlotIdx, now);
			return;
		}

		// Ensure we hold the main weapon slot outside of warping
		if (player.getInventory().getSelectedSlot() != weaponSlotIdx) {
			input.setUseHeld(mc, false);
			queuedSlot = weaponSlotIdx;
		}

		boolean shootable = target != null && target.lineOfSight()
				&& target.distance() <= activeRange;
		boolean holdingWeapon = player.getInventory().getSelectedSlot() == weaponSlotIdx;

		// 3. Recovery state: step around wide obstacles with cliff guard, STILL shooting if a target is in range!
		if (state == State.RECOVERING) {
			double recoveryMoved = Math.hypot(player.getX() - recoveryStartX, player.getZ() - recoveryStartZ);
			boolean clearedEarly = (now - recoveryStartedMs) >= RECOVERY_MIN_MS
					&& recoveryMoved >= RECOVERY_CLEAR_DIST;
			if (now >= recoveryUntilMs || clearedEarly) {
				state = target != null ? State.ENGAGING : State.ROAMING;
				lastPathPlanMs = 0L;
				resetStuckBaseline(player, now);
			} else {
				// Re-check cliff safety on every recovery tick — NEVER walk/jump into the void!
				if (Double.isNaN(recoveryYaw) || !ZealotSteering.hasSafeGroundAhead(mc, recoveryYaw)) {
					recoveryYaw = steering.findBreakoutYaw(mc, player.getYRot(), now);
				}
				if (shootable) {
					aim.applyToPlayer(mc, target.yaw(), target.pitch(),
							settings.getTurnSpeedDps(), settings.isMouseSteps());
					handleWeaponCombat(mc, player, target, sel, holdingWeapon, shootable, now);
				} else {
					input.setUseHeld(mc, false);
					double lookYaw = Double.isNaN(recoveryYaw) ? player.getYRot() : recoveryYaw;
					aim.applyToPlayer(mc, lookYaw, cruisePitchDeg,
							settings.getTurnSpeedDps(), settings.isMouseSteps());
				}
				MoveWant airSafety = !player.onGround() && !Double.isNaN(recoveryYaw)
						? steering.computeAirborneSafetyMove(mc, recoveryYaw, player.getYRot())
						: null;
				if (airSafety != null) {
					input.apply(mc, airSafety, true);
				} else if (!Double.isNaN(recoveryYaw) && ZealotSteering.hasSafeGroundAhead(mc, recoveryYaw)) {
					boolean safeJump = player.onGround() && player.horizontalCollision
							&& ZealotSteering.isJumpLandingSafe(mc, recoveryYaw);
					MoveWant move = ZealotSteering.wasdForHeading(
							recoveryYaw, player.getYRot(), safeJump, true, input.lastMove());
					input.apply(mc, move);
				} else {
					input.releaseMovement(mc);
				}
				return;
			}
		}

		// 4. Determine 3D movement goal (target or patrol ring)
		double goalX;
		double goalY;
		double goalZ;
		if (target != null) {
			state = State.ENGAGING;
			goalX = target.x();
			goalY = target.y();
			goalZ = target.z();
		} else if (settings.isRoamWhenEmpty()) {
			state = State.ROAMING;
			Waypoint wp = roamer.currentWaypoint(player.getX(), player.getY(), player.getZ(),
					player.getYRot(), settings.isTargetBruiser());
			if (wp == null) {
				// Outside known End arenas: stay put and hand camera control back to the player.
				pathfinder.clear();
				input.releaseAll(mc);
				aim.releaseCamera();
				resetStuckBaseline(player, now);
				return;
			}
			goalX = wp.x();
			goalY = wp.y();
			goalZ = wp.z();
		} else {
			// Roam OFF & no target: release keys AND invalidate camera smoothing so mouse look stays free.
			state = State.ROAMING;
			pathfinder.clear();
			input.releaseAll(mc);
			aim.releaseCamera();
			resetStuckBaseline(player, now);
			return;
		}

		// 5. 3D A* + string-pulled pathfinding with periodic & goal-shift replanning
		PathSnapshot path = updatePath(mc, player, goalX, goalY, goalZ, now);
		double goalHorizDist = Math.hypot(goalX - player.getX(), goalZ - player.getZ());

		Point nextNode = path.activeWaypoint();
		double navX = nextNode != null ? nextNode.x() : goalX;
		double navZ = nextNode != null ? nextNode.z() : goalZ;
		double pathYaw = RotationMath.wrapDegrees(
				RotationMath.targetYaw(navX - player.getX(), navZ - player.getZ()));
		boolean pathJumpHint = nextNode != null && nextNode.jumpNode()
				&& player.onGround() && nextNode.horizDist(player.getX(), player.getZ()) <= 1.65;

		// Local reactive safety guard (cliff/water safety, Jump Boost landing guard, dynamic obstacles)
		ZealotSteering.Plan steer = steering.steerAroundObstacles(mc, pathYaw, now);
		double moveYaw = steer.steeredYaw();
		boolean needsJump = steer.needsJump()
				|| (pathJumpHint && !steer.pathBlocked() && ZealotSteering.isJumpLandingSafe(mc, moveYaw));
		boolean allowSprint = !steer.suppressSprint();

		// Evaluate path-aligned warp corridor (requires >= 7.2 m full body-sweep clearance; eliminates wall-TPs!)
		// In Death Bow mode, don't interrupt an already shootable long-range target with AOTE.
		boolean warpAllowedNow = !(shortbow && shootable)
				&& canConsiderWarp(player, goalHorizDist, warpSlotIdx, weaponSlotIdx, now);
		WarpPreview warpPreview = warpAllowedNow
				? ZealotPathfinder.planWarpAlongPath(mc, path, settings.getWarpMinDistance())
				: null;
		path = pathfinder.advance(player.getX(), player.getY(), player.getZ(), warpPreview);

		// 6. Camera aim: shootable targets first (pre-track further in Death Bow mode), else warp corridor, else cruise
		double aimPreTrackMult = shortbow ? 1.25 : 1.15;
		double desiredCamYaw;
		double desiredCamPitch;
		if (target != null && target.lineOfSight() && target.distance() <= activeRange * aimPreTrackMult) {
			desiredCamYaw = target.yaw();
			desiredCamPitch = target.pitch();
		} else if (warpPreview != null) {
			desiredCamYaw = warpPreview.yaw();
			desiredCamPitch = warpPreview.pitch();
		} else {
			desiredCamYaw = moveYaw;
			desiredCamPitch = cruisePitchDeg;
		}
		aim.applyToPlayer(mc, desiredCamYaw, desiredCamPitch, settings.getTurnSpeedDps(), settings.isMouseSteps());

		// 7. Run-and-gun movement: 9.5 m ranged (FoT), 14 m (Death Bow), 2.6 m melee weave, 2.2/6.0 m Special
		boolean weaponOnCooldown = (lastCastMs + lastWeaponCooldownMs - now) > 250L;
		double stopDist = target != null
				? approachStopDistance(target.type(), settings.isMeleeWeave(), weaponOnCooldown,
						target.horizontalDist(), shortbow)
				: NORMAL_APPROACH_STOP_DIST;
		boolean shouldMove = !steer.pathBlocked()
				&& (target == null || target.horizontalDist() > stopDist || !target.lineOfSight());
		MoveWant airborneSafety = !player.onGround()
				? steering.computeAirborneSafetyMove(mc, moveYaw, player.getYRot())
				: null;
		if (airborneSafety != null) {
			// Mid-air water/cliff brake overrides forward drift so Jump Boost arcs land back on dry ground!
			input.apply(mc, airborneSafety, true);
		} else if (shouldMove) {
			MoveWant move = ZealotSteering.wasdForHeading(
					moveYaw, player.getYRot(), needsJump, allowSprint, input.lastMove());
			input.apply(mc, move);
			checkStuck(mc, player, target, shootable, pathYaw, now);
		} else {
			input.releaseMovement(mc);
			resetStuckBaseline(player, now);
		}

		// 8. Weapon combat: short humanized Slot 1 right-click hold + Special Zealot left-click melee
		if (handleWeaponCombat(mc, player, target, sel, holdingWeapon, shootable, now)) {
			return;
		}

		// 9. Trigger Slot 2 AOTE/AOTV warp ONLY along a corridor-verified clear path with aligned camera
		if (warpPreview != null && isWarpAlignedAndValid(mc, player, warpPreview, goalX, goalZ)) {
			input.setUseHeld(mc, false);
			int extra = (int) Math.floor((goalHorizDist - settings.getWarpMinDistance()) / 8.0);
			int desiredClicks = Math.max(1, Math.min(settings.getWarpMaxChained(), 1 + extra));
			startWarpBurst(warpSlotIdx, desiredClicks, warpPreview.yaw(), warpPreview.pitch());
		}
	}

	private PathSnapshot updatePath(Minecraft mc, LocalPlayer player, double goalX, double goalY, double goalZ, long now) {
		PathSnapshot cur = pathfinder.snapshot();
		boolean goalShifted = Math.hypot(goalX - lastPathGoalX, goalZ - lastPathGoalZ) > 2.2;
		boolean stale = (now - lastPathPlanMs) >= PATH_REPLAN_INTERVAL_MS;
		boolean deviated = cur.isValid() && cur.activeWaypoint() != null
				&& cur.activeWaypoint().horizDist(player.getX(), player.getZ()) > 16.0;
		if (!cur.isValid() || goalShifted || stale || deviated) {
			cur = pathfinder.plan(mc, goalX, goalY, goalZ, now);
			lastPathPlanMs = now;
			lastPathGoalX = goalX;
			lastPathGoalZ = goalZ;
		}
		return pathfinder.advance(player.getX(), player.getY(), player.getZ(), cur.warpPreview());
	}

	/**
	 * Handles weapon combat for both modes:
	 *   - Death Bow / Shortbow: vanilla left-click instant arrow firing with distance-scaled hitbox aim tolerances.
	 *   - Ability (FoT): humanized short right-click holds + Special Zealot / Melee Weave left-clicks.
	 * Returns {@code true} if an attack action fired on this tick (skips warp start for this tick).
	 */
	private boolean handleWeaponCombat(Minecraft mc, LocalPlayer player, Candidate target, Selection sel,
			boolean holdingWeapon, boolean shootable, long now) {
		if (target == null || !holdingWeapon) {
			input.setUseHeld(mc, false);
			return false;
		}
		if (effectiveShortbowMode) {
			return handleShortbowCombat(mc, player, target, sel, shootable, now);
		}
		double targetAngErr = Math.hypot(
				Math.abs(RotationMath.yawDelta(target.yaw(), player.getYRot())),
				Math.abs(target.pitch() - player.getXRot()));
		boolean manaAllowsWeapon = !hasFreshMana(now) || weaponManaCost <= 0
				|| stats.manaCurrent() >= weaponManaCost;
		boolean aligned = shootable && targetAngErr <= settings.getAimToleranceDeg();

		// Humanized short right-click hold: starts slightly before or after cooldown and holds 120..360 ms
		// (vanilla repeats USE_ITEM every 4 ticks while held, matching manual play and absorbing server lag).
		long readyAt = lastCastMs + lastWeaponCooldownMs;
		long holdStartAt = readyAt - nextPreHoldLeadMs;
		if (aligned && manaAllowsWeapon && now >= holdStartAt) {
			if (now >= useHoldUntilMs) {
				useHoldUntilMs = now + 120L + random.nextInt(241);
			}
			input.setUseHeld(mc, true);
			if (now >= readyAt) {
				// Guarantee >= 220 ms hold after readyAt so vanilla's 4-tick repeat always fires post-cooldown.
				useHoldUntilMs = Math.max(useHoldUntilMs, now + 220L + random.nextInt(140));
				lastCastMs = now;
				if (firstCastOnTargetMs < 0L) {
					firstCastOnTargetMs = now;
				}
				nextPreHoldLeadMs = rollPreHoldLeadMs();
				castsOnCurrentTarget++;
				snapshotPendingTargets(target, sel, now, false);
				stats.recordCast();
				MacroLogger.get().detail(String.format(Locale.ROOT,
						"ZEALOT_CAST id=%d dist=%.1f cluster=%d err=%.1f hp=%d",
						target.entityId(), target.distance(), target.clusterSize(), targetAngErr, target.currentHp()));
				return true;
			}
		} else if (!aligned || !manaAllowsWeapon || now >= useHoldUntilMs) {
			input.setUseHeld(mc, false);
		}

		// Left-click melee: always on Special Zealots, and woven into nearby Zealots/Bruisers when Melee Weave is ON
		Entity picked = mc.crosshairPickEntity;
		int meleeEntityId = target.entityId();
		boolean crosshairOnZealot = false;
		if (picked != null && picked.isAlive()) {
			if (picked.getId() == target.entityId()) {
				crosshairOnZealot = true;
			} else {
				for (Candidate other : sel.evaluated()) {
					if (other.entityId() == picked.getId()) {
						crosshairOnZealot = true;
						meleeEntityId = other.entityId();
						break;
					}
				}
			}
		}
		if (canMeleeAttack(target, crosshairOnZealot, targetAngErr, settings.isMeleeWeave(), now, nextSpecialMeleeReadyMs)) {
			queuedAttackClick = true;
			nextSpecialMeleeReadyMs = now + 115L + random.nextInt(70);
			pendingCastTargets.put(meleeEntityId, new PendingTarget(target.x(), target.y(), target.z()));
			pendingCastAtMs = now;
			MacroLogger.get().detail(String.format(Locale.ROOT,
					"%s id=%d dist=%.1f err=%.1f crosshair=%s",
					target.type() == ZealotType.SPECIAL ? "ZEALOT_SPECIAL_MELEE" : "ZEALOT_MELEE_WEAVE",
					meleeEntityId, target.distance(), targetAngErr, crosshairOnZealot));
			return true;
		}
		return false;
	}

	/**
	 * Left-click Shortbow (Death Bow) combat: NEVER holds right-click (avoids vanilla bow draw slowdown),
	 * fires instant arrows on {@code keyAttack} click with distance-scaled Enderman hitbox tolerances.
	 */
	private boolean handleShortbowCombat(Minecraft mc, LocalPlayer player, Candidate target, Selection sel,
			boolean shootable, long now) {
		input.setUseHeld(mc, false);
		if (now < nextBowShotReadyMs) {
			return false;
		}
		double yawErr = Math.abs(RotationMath.yawDelta(target.yaw(), player.getYRot()));
		double pitchErr = Math.abs(target.pitch() - player.getXRot());
		double yawTol = ZealotBallistics.bowYawToleranceDeg(target.horizontalDist(), settings.getAimToleranceDeg());
		double pitchTol = ZealotBallistics.bowPitchToleranceDeg(target.horizontalDist(), settings.getAimToleranceDeg());

		boolean crosshairOnZealot = isCrosshairOnZealot(mc, target, sel);
		boolean aligned = shootable && yawErr <= yawTol && pitchErr <= pitchTol;
		if (!aligned && !crosshairOnZealot) {
			return false;
		}

		queuedAttackClick = true;
		lastCastMs = now;
		if (firstCastOnTargetMs < 0L) {
			firstCastOnTargetMs = now;
		}
		long baseCd = Math.max(150L, lastWeaponCooldownMs);
		nextBowShotReadyMs = now + rollShortbowClickDelayMs(baseCd, random);
		castsOnCurrentTarget++;
		snapshotPendingTargets(target, sel, now, true);
		stats.recordCast();
		MacroLogger.get().detail(String.format(Locale.ROOT,
				"ZEALOT_BOW_SHOT id=%d dist=%.1f cluster=%d yerr=%.1f perr=%.1f hp=%d",
				target.entityId(), target.distance(), target.clusterSize(), yawErr, pitchErr, target.currentHp()));

		// After landing 2 aimed shots on a non-Special mob, softly switch to the next live shootable pack
		// instead of pumping extra wasted arrows during the ~450 ms ping+flight death confirmation delay!
		if (target.type() != ZealotType.SPECIAL && castsOnCurrentTarget >= SHORTBOW_SOFT_SWITCH_SHOTS
				&& hasOtherShootableTarget(sel.evaluated(), target.entityId(), activeWeaponRange(), now)) {
			selector.softDeprioritize(target.entityId(), now, SHORTBOW_SOFT_SWITCH_MS);
		}
		return true;
	}

	private boolean hasOtherShootableTarget(List<Candidate> all, int excludeId, double activeRange, long now) {
		for (Candidate c : all) {
			if (c.entityId() == excludeId) continue;
			if (!c.lineOfSight() || c.distance() > activeRange) continue;
			if (selector.isIgnored(c.entityId(), now) || selector.isSoftDeprioritized(c.entityId(), now)) continue;
			return true;
		}
		return false;
	}

	/**
	 * Varied human-like left-click cadence for Shortbow firing:
	 * ~35% quick taps (135..225 ms, naturally landing some clicks inside the 250 ms server cooldown like a human),
	 * ~55% steady taps (230..295 ms), ~10% brief pauses (300..365 ms).
	 */
	static long rollShortbowClickDelayMs(long baseCooldownMs, Random rng) {
		double scale = Math.max(0.6, baseCooldownMs / 250.0);
		double u = rng.nextDouble();
		long raw;
		if (u < 0.35) {
			raw = 135L + rng.nextInt(91); // 135..225 ms
		} else if (u < 0.90) {
			raw = 230L + rng.nextInt(66); // 230..295 ms
		} else {
			raw = 300L + rng.nextInt(66); // 300..365 ms
		}
		return Math.max(110L, Math.round(raw * scale));
	}

	private static boolean isCrosshairOnZealot(Minecraft mc, Candidate target, Selection sel) {
		Entity picked = mc.crosshairPickEntity;
		if (picked == null || !picked.isAlive()) return false;
		if (picked.getId() == target.entityId()) return true;
		for (Candidate other : sel.evaluated()) {
			if (other.entityId() == picked.getId()) {
				return true;
			}
		}
		return false;
	}

	private void snapshotPendingTargets(Candidate target, Selection sel, long now, boolean shortbow) {
		if (!shortbow || pendingCastTargets.size() > 36) {
			pendingCastTargets.clear();
		}
		pendingCastTargets.put(target.entityId(), new PendingTarget(target.x(), target.y(), target.z()));
		double radius = shortbow
				? Math.max(settings.getClusterRadius() + 8.0, 18.0)
				: settings.getClusterRadius() + 2.0;
		double trackRadiusSq = radius * radius;
		for (Candidate other : sel.evaluated()) {
			if (other.entityId() == target.entityId()) continue;
			double dx = other.x() - target.x();
			double dy = other.y() - target.y();
			double dz = other.z() - target.z();
			if (dx * dx + dy * dy + dz * dz <= trackRadiusSq) {
				pendingCastTargets.put(other.entityId(), new PendingTarget(other.x(), other.y(), other.z()));
			}
		}
		pendingCastAtMs = now;
	}

	private void updatePendingKills(Minecraft mc, LocalPlayer player, long now) {
		if (pendingCastTargets.isEmpty()) return;
		if (now - pendingCastAtMs > 2_500L) {
			pendingCastTargets.clear();
			return;
		}
		double maxConfirmDist = effectiveShortbowMode ? BOW_KILL_CONFIRM_MAX_DIST : KILL_CONFIRM_MAX_DIST;
		for (Iterator<Map.Entry<Integer, PendingTarget>> it = pendingCastTargets.entrySet().iterator(); it.hasNext(); ) {
			Map.Entry<Integer, PendingTarget> entry = it.next();
			Entity e = mc.level.getEntity(entry.getKey());
			if (e != null) {
				boolean dead = !e.isAlive() || (e instanceof LivingEntity le && le.getHealth() <= 0.0f);
				if (dead) {
					stats.recordKill();
					it.remove();
				}
			} else {
				// Only count entity removal as a kill when well inside server tracking range (not AOTE unload).
				PendingTarget p = entry.getValue();
				double d = Math.hypot(p.x() - player.getX(), p.z() - player.getZ());
				if (d <= maxConfirmDist) {
					stats.recordKill();
				}
				it.remove();
			}
		}
	}

	/** Updates target tracking; returns {@code true} if the target was just abandoned and needs re-selection. */
	private boolean updateTargetHealthAndTimeout(Candidate target, double activeRange, boolean shortbow, long now) {
		if (target.entityId() != targetId) {
			acquireTarget(target, activeRange, now);
			return false;
		}
		if (target.hasHp()) {
			if (targetInitialHp < 0) {
				targetInitialHp = target.currentHp();
			} else if (target.currentHp() < targetInitialHp) {
				targetDamaged = true;
			}
		}
		if (targetInRangeAtMs < 0 && target.lineOfSight() && target.distance() <= activeRange) {
			targetInRangeAtMs = now;
		}
		if (shouldAbandonUnkillable(target.type(), castsOnCurrentTarget, targetDamaged, shortbow,
				now, firstCastOnTargetMs, lastCastMs)) {
			selector.ignore(target.entityId(), now, UNKILLABLE_IGNORE_MS);
			MacroLogger.get().detail("ZEALOT_TARGET_UNKILLABLE id=" + target.entityId()
					+ " casts=" + castsOnCurrentTarget + " hp=" + target.currentHp());
			resetTargetTracking();
			return true;
		}
		boolean timedOut;
		if (target.type() == ZealotType.SPECIAL) {
			timedOut = (now - targetAcquiredAtMs) > SPECIAL_TARGET_TIMEOUT_MS;
		} else if (targetInRangeAtMs >= 0) {
			long inRangeLimit = shortbow ? SHORTBOW_IN_RANGE_TIMEOUT_MS : IN_RANGE_TIMEOUT_MS;
			timedOut = (now - targetInRangeAtMs) > inRangeLimit;
		} else {
			timedOut = (now - targetAcquiredAtMs) > CHASE_TIMEOUT_MS;
		}
		if (timedOut) {
			selector.ignore(target.entityId(), now);
			MacroLogger.get().detail("ZEALOT_TARGET_TIMEOUT id=" + target.entityId());
			resetTargetTracking();
			return true;
		}
		return false;
	}

	private void acquireTarget(Candidate target, double activeRange, long now) {
		targetId = target.entityId();
		targetAcquiredAtMs = now;
		targetInRangeAtMs = (target.lineOfSight() && target.distance() <= activeRange) ? now : -1L;
		firstCastOnTargetMs = -1L;
		targetInitialHp = target.hasHp() ? target.currentHp() : -1;
		targetDamaged = false;
		castsOnCurrentTarget = 0;
	}

	private void resetTargetTracking() {
		targetId = -1;
		targetInRangeAtMs = -1L;
		firstCastOnTargetMs = -1L;
		targetInitialHp = -1;
		targetDamaged = false;
		castsOnCurrentTarget = 0;
		currentTarget = null;
	}

	private boolean canConsiderWarp(LocalPlayer player, double goalHorizDist,
			int warpSlotIdx, int weaponSlotIdx, long now) {
		if (!settings.isAutoWarp() || warpSlotIdx == weaponSlotIdx) return false;
		if (now - lastWarpBurstEndMs < WARP_BURST_COOLDOWN_MS) return false;
		if (goalHorizDist < settings.getWarpMinDistance()) return false;
		ItemStack warpStack = player.getInventory().getItem(warpSlotIdx);
		if (warpStack == null || warpStack.isEmpty()) return false;
		int requiredMana = Math.max(settings.getMinManaForWarp(), Math.max(0, warpManaCost));
		return !hasFreshMana(now) || stats.manaCurrent() >= requiredMana;
	}

	private static boolean isWarpAlignedAndValid(Minecraft mc, LocalPlayer player, WarpPreview preview,
			double goalX, double goalZ) {
		if (Math.abs(RotationMath.yawDelta(preview.yaw(), player.getYRot())) > 10.0) return false;
		if (Math.abs(preview.pitch() - player.getXRot()) > 6.0) return false;
		return ZealotPathfinder.validateWarpCorridor(mc.level, player, player.getEyePosition(),
				player.getYRot(), player.getXRot(), goalX, goalZ) != null;
	}

	private void startWarpBurst(int warpSlotIdx, int clicks, double lockedYaw, double lockedPitch) {
		state = State.WARPING;
		queuedSlot = warpSlotIdx;
		warpPlan.start(clicks, lockedYaw, lockedPitch);
		MacroLogger.get().detail(String.format(Locale.ROOT,
				"ZEALOT_WARP_START clicks=%d yaw=%.1f pitch=%.1f", clicks, lockedYaw, lockedPitch));
	}

	private void tickWarping(Minecraft mc, LocalPlayer player, Candidate target,
			int weaponSlotIdx, int warpSlotIdx, long now) {
		double goalX;
		double goalZ;
		if (target != null) {
			goalX = target.x();
			goalZ = target.z();
		} else {
			Waypoint wp = roamer.currentWaypoint(player.getX(), player.getY(), player.getZ(),
					player.getYRot(), settings.isTargetBruiser());
			if (wp != null) {
				goalX = wp.x();
				goalZ = wp.z();
			} else {
				goalX = player.getX();
				goalZ = player.getZ();
			}
		}

		// Hold aim on the locked path-corridor warp orientation (never snap into a wall/pillar).
		double warpYaw = warpPlan.lockedYaw();
		double warpPitch = warpPlan.lockedPitch();
		aim.applyToPlayer(mc, warpYaw, warpPitch, settings.getTurnSpeedDps(), settings.isMouseSteps());

		if (ZealotSteering.hasSafeGroundAhead(mc, warpYaw)) {
			input.apply(mc, ZealotSteering.wasdForHeading(warpYaw, player.getYRot(), false));
		} else {
			input.releaseMovement(mc);
		}

		double dist = Math.hypot(goalX - player.getX(), goalZ - player.getZ());
		boolean holdingWarp = player.getInventory().getSelectedSlot() == warpSlotIdx;
		boolean alreadyBowShootable = effectiveShortbowMode && target != null
				&& target.lineOfSight() && target.distance() <= activeWeaponRange();
		// Re-validate full 7.2 m body-sweep corridor from current position before EVERY click!
		WarpPreview liveWarp = !alreadyBowShootable && dist >= activeWeaponRange() * 0.72
				? ZealotPathfinder.validateWarpCorridor(mc.level, player, player.getEyePosition(),
						player.getYRot(), player.getXRot(), goalX, goalZ)
				: null;
		pathfinder.advance(player.getX(), player.getY(), player.getZ(), liveWarp);
		boolean safeToContinue = liveWarp != null;

		Action action = warpPlan.tick(holdingWarp, safeToContinue);
		switch (action) {
			case WAIT -> { }
			case SELECT_WARP_SLOT -> queuedSlot = warpSlotIdx;
			case CLICK_WARP -> {
				AlertMonitor.expectTeleport();
				queuedUseClick = true;
				stats.recordWarp();
			}
			case RETURN_WEAPON_SLOT -> {
				queuedSlot = weaponSlotIdx;
				lastWarpBurstEndMs = now;
				lastPathPlanMs = 0L; // Replan immediately from post-TP position
				state = target != null ? State.ENGAGING : State.ROAMING;
				resetStuckBaseline(player, now);
			}
		}
	}

	private static boolean isPlayerInWater(Minecraft mc, LocalPlayer player) {
		return player.isInWater() || player.isUnderWater()
				|| !mc.level.getFluidState(player.blockPosition()).isEmpty();
	}

	/**
	 * Drives 2-stage water escape: overhang breakout -> vertical UP AOTE warp -> mid-air horizontal AOTE
	 * onto verified dry inland ground (or quick swim-out on a shallow 1-block bank).
	 */
	private void tickWaterEscape(Minecraft mc, LocalPlayer player, Candidate target,
			int weaponSlotIdx, int warpSlotIdx, boolean inWaterNow, long now) {
		input.setUseHeld(mc, false);
		ZealotWaterEscape.Phase prevPhase = waterEscape.phase();
		if (prevPhase == ZealotWaterEscape.Phase.INACTIVE) {
			MacroLogger.get().detail(String.format(Locale.ROOT,
					"ZEALOT_WATER_ESCAPE start pos=(%.1f,%.1f,%.1f)", player.getX(), player.getY(), player.getZ()));
		}

		boolean onDryGround = !inWaterNow && player.onGround()
				&& ZealotSteering.hasDryGroundBelow(mc.level, player.getX(), player.getY(), player.getZ(), 1.5);
		int overheadClear = ZealotPathfinder.overheadClearance(mc, 9);
		Point shore = ZealotPathfinder.findNearestDryLand(mc, 18);
		Point openSkyWater = overheadClear < ZealotWaterEscape.MIN_OVERHEAD_FOR_UP_WARP
				? ZealotPathfinder.findNearestOpenSkyWater(mc, 10)
				: null;

		boolean warpConfigured = settings.isAutoWarp() && warpSlotIdx != weaponSlotIdx
				&& !player.getInventory().getItem(warpSlotIdx).isEmpty();
		boolean manaOk = !hasFreshMana(now) || warpManaCost <= 0 || stats.manaCurrent() >= warpManaCost;
		boolean canWarpNow = warpConfigured && manaOk
				&& (now - lastWarpBurstEndMs) >= WATER_RESCUE_COOLDOWN_MS;
		boolean holdingWarp = player.getInventory().getSelectedSlot() == warpSlotIdx;

		double preferredYaw = shore != null
				? RotationMath.wrapDegrees(RotationMath.targetYaw(shore.x() - player.getX(), shore.z() - player.getZ()))
				: player.getYRot();
		double bestUpPitch = -84.0;
		double bestUpClear = 0.0;
		if (canWarpNow || waterEscape.shouldKeepWarpSlot()) {
			for (double testPitch : new double[] { -84.0, -78.0, -72.0 }) {
				double clear = ZealotPathfinder.probeUpwardWarpClearance(mc.level, player, preferredYaw, testPitch, 10.0);
				if (clear > bestUpClear) {
					bestUpClear = clear;
					bestUpPitch = testPitch;
				}
			}
		}

		WarpPreview horizPlan = (prevPhase == ZealotWaterEscape.Phase.WARP_UP_WAIT
				|| prevPhase == ZealotWaterEscape.Phase.WARP_HORIZ_AIM)
				? ZealotPathfinder.planHorizontalWaterRescue(mc, shore)
				: null;

		ZealotWaterEscape.Inputs inputs = new ZealotWaterEscape.Inputs(
				inWaterNow, onDryGround,
				player.getX(), player.getY(), player.getZ(),
				player.getYRot(), player.getXRot(),
				overheadClear, canWarpNow, holdingWarp,
				shore, openSkyWater, bestUpPitch, bestUpClear, horizPlan, now);
		ZealotWaterEscape.Output out = waterEscape.tick(inputs);

		if (out.phase() != prevPhase && out.phase() == ZealotWaterEscape.Phase.ESCAPE_OVERHANG) {
			MacroLogger.get().detail(String.format(Locale.ROOT,
					"ZEALOT_WATER_OVERHANG pos=(%.1f,%.1f,%.1f) overhead=%d openSky=%s",
					player.getX(), player.getY(), player.getZ(), overheadClear,
					openSkyWater != null ? String.format(Locale.ROOT, "(%.1f,%.1f,%.1f)",
							openSkyWater.x(), openSkyWater.y(), openSkyWater.z()) : "none"));
		}

		switch (out.action()) {
			case NONE -> {
				if (!waterEscape.shouldKeepWarpSlot() && player.getInventory().getSelectedSlot() != weaponSlotIdx) {
					queuedSlot = weaponSlotIdx;
				}
			}
			case SELECT_WARP_SLOT -> queuedSlot = warpSlotIdx;
			case CLICK_WARP_UP -> {
				AlertMonitor.expectTeleport();
				queuedUseClick = true;
				stats.recordWarp();
				MacroLogger.get().detail(String.format(Locale.ROOT,
						"ZEALOT_WATER_RESCUE_UP pos=(%.1f,%.1f,%.1f) yaw=%.1f pitch=%.1f clear=%.1f",
						player.getX(), player.getY(), player.getZ(), out.aimYaw(), out.aimPitch(), bestUpClear));
			}
			case CLICK_WARP_HORIZ -> {
				AlertMonitor.expectTeleport();
				queuedUseClick = true;
				stats.recordWarp();
				WarpPreview wp = out.visualPreview();
				MacroLogger.get().detail(String.format(Locale.ROOT,
						"ZEALOT_WATER_RESCUE_HORIZ from=(%.1f,%.1f,%.1f) land=(%.1f,%.1f,%.1f) yaw=%.1f pitch=%.1f",
						player.getX(), player.getY(), player.getZ(),
						wp != null ? wp.toX() : 0.0, wp != null ? wp.toY() : 0.0, wp != null ? wp.toZ() : 0.0,
						out.aimYaw(), out.aimPitch()));
			}
			case RETURN_WEAPON_SLOT -> {
				queuedSlot = weaponSlotIdx;
				lastWarpBurstEndMs = now;
				lastPathPlanMs = 0L;
				resetStuckBaseline(player, now);
			}
		}

		if (out.finished()) {
			state = target != null ? State.ENGAGING : State.ROAMING;
			lastPathPlanMs = 0L;
			resetStuckBaseline(player, now);
			MacroLogger.get().detail(String.format(Locale.ROOT,
					"ZEALOT_WATER_ESCAPE done pos=(%.1f,%.1f,%.1f)", player.getX(), player.getY(), player.getZ()));
			return;
		}

		state = waterEscape.isWarpingPhase() ? State.WARPING : State.RECOVERING;

		if (out.visualGoal() != null) {
			pathfinder.publishDirect(out.visualGoal().x(), out.visualGoal().y(), out.visualGoal().z(),
					out.holdJump(), out.visualPreview(), now);
		} else if (out.visualPreview() != null) {
			WarpPreview wp = out.visualPreview();
			pathfinder.publishDirect(wp.toX(), wp.toY(), wp.toZ(), false, wp, now);
		}

		double speedDps = out.unclampedPitch()
				? Math.max(settings.getTurnSpeedDps(), 215.0 + random.nextInt(75))
				: settings.getTurnSpeedDps();
		if (out.unclampedPitch()) {
			aim.applyToPlayerUnclampedPitch(mc, out.aimYaw(), out.aimPitch(), speedDps, settings.isMouseSteps());
		} else {
			aim.applyToPlayer(mc, out.aimYaw(), out.aimPitch(), speedDps, settings.isMouseSteps());
		}

		if (out.moveActive()) {
			input.apply(mc, ZealotSteering.wasdForHeading(
					out.moveYaw(), player.getYRot(), out.holdJump(), false, input.lastMove()));
		} else if (out.holdJump()) {
			input.apply(mc, new MoveWant(false, false, false, false, false, true));
		} else {
			input.releaseMovement(mc);
		}
	}

	private void checkStuck(Minecraft mc, LocalPlayer player, Candidate target, boolean shootable,
			double goalYaw, long now) {
		double moved = Math.hypot(player.getX() - stuckRefX, player.getZ() - stuckRefZ);
		if (player.horizontalCollision) {
			horizCollisionTicks++;
		} else {
			horizCollisionTicks = 0;
		}
		if (moved >= STUCK_MIN_MOVE) {
			resetStuckBaseline(player, now);
			return;
		}
		if (!isStuck(moved, now - stuckRefMs, horizCollisionTicks, player.onGround())) {
			return;
		}
		// Never ignore a currently shootable target or a Special Zealot just because feet bumped a block.
		if (target != null && !shootable && target.type() != ZealotType.SPECIAL) {
			selector.ignore(target.entityId(), now);
			resetTargetTracking();
		} else if (target == null) {
			roamer.skipCurrent();
		}
		int colTicks = horizCollisionTicks;
		recoveryYaw = steering.findBreakoutYaw(mc, goalYaw, now);
		recoveryStartedMs = now;
		recoveryUntilMs = now + RECOVERY_DURATION_MS;
		recoveryStartX = player.getX();
		recoveryStartZ = player.getZ();
		state = State.RECOVERING;
		resetStuckBaseline(player, now);
		MacroLogger.get().detail(String.format(Locale.ROOT,
				"ZEALOT_STUCK_RECOVERY yaw=%s moved=%.2f hcol=%d",
				Double.isNaN(recoveryYaw) ? "HALT" : String.format(Locale.ROOT, "%.1f", recoveryYaw),
				moved, colTicks));
	}

	private void resetStuckBaseline(LocalPlayer player, long now) {
		stuckRefX = player.getX();
		stuckRefZ = player.getZ();
		stuckRefMs = now;
		horizCollisionTicks = 0;
	}

	private void refreshItemLore(LocalPlayer player, int weaponSlotIdx, int warpSlotIdx) {
		ItemStack weapon = player.getInventory().getItem(weaponSlotIdx);
		ItemStack warp = player.getInventory().getItem(warpSlotIdx);
		boolean refreshPeriodic = ++loreRefreshTick >= LORE_REFRESH_TICKS;
		if (refreshPeriodic) {
			loreRefreshTick = 0;
		}
		if (refreshPeriodic || weapon != cachedWeaponStack) {
			cachedWeaponStack = weapon;
			cachedWeaponInfo = WeaponLoreParser.readItem(weapon);
			cachedWeaponShortbow = WeaponLoreParser.isShortbow(weapon);
		}
		if (refreshPeriodic || warp != cachedWarpStack) {
			cachedWarpStack = warp;
			cachedWarpInfo = WeaponLoreParser.readItem(warp);
		}
		effectiveShortbowMode = resolveShortbowMode(settings.getWeaponMode(), cachedWeaponShortbow);
		long override = settings.getWeaponCooldownOverrideMs();
		if (override > 0) {
			lastWeaponCooldownMs = override;
		} else if (effectiveShortbowMode) {
			lastWeaponCooldownMs = cachedWeaponInfo.cooldownMs() > 0
					? cachedWeaponInfo.cooldownMs()
					: WeaponLoreParser.DEFAULT_SHORTBOW_COOLDOWN_MS;
		} else {
			lastWeaponCooldownMs = cachedWeaponInfo.cooldownMs() > 0
					? cachedWeaponInfo.cooldownMs()
					: WeaponLoreParser.DEFAULT_WEAPON_COOLDOWN_MS;
		}
		weaponManaCost = effectiveShortbowMode ? 0 : cachedWeaponInfo.manaCost();
		warpManaCost = cachedWarpInfo.manaCost();
	}

	static boolean resolveShortbowMode(ZealotWeaponMode configured, boolean itemIsShortbow) {
		if (configured == ZealotWeaponMode.DEATH_BOW) return true;
		if (configured == ZealotWeaponMode.ABILITY) return false;
		return itemIsShortbow;
	}

	private boolean hasFreshMana(long now) {
		return stats.hasMana() && (now - lastManaUpdateMs) <= MANA_STALE_MS;
	}

	private void checkManaAvailability(long now) {
		if (!manaUnavailableLogged && settings.isAutoWarp() && settings.getMinManaForWarp() > 0
				&& (now - sessionStartMs) > MANA_STALE_MS && !hasFreshMana(now)) {
			manaUnavailableLogged = true;
			MacroLogger.get().log("ZEALOT_MANA_UNAVAILABLE action-bar mana not received; mana reserve bypassed");
		}
	}

	private void updateCruisePitch(long now) {
		if (now >= nextCruisePitchChangeMs) {
			cruisePitchDeg = rollCruisePitch();
			nextCruisePitchChangeMs = now + 1_200L + random.nextInt(1_600);
		}
	}

	private double rollCruisePitch() {
		return -2.0 + random.nextDouble() * 11.0; // organic [-2°, +9°] drift
	}

	private long rollPreHoldLeadMs() {
		// [-60..+240] ms: ~75% start holding right-click slightly before cooldown expires (human cadence)
		return -60L + random.nextInt(301);
	}

	/** Server game/action-bar message hook: tracks live Mana and Summoning Eye drops. */
	public void onGameMessage(String raw, boolean overlay) {
		if (raw == null || raw.isEmpty()) return;
		if (overlay) {
			ManaReading mana = WeaponLoreParser.parseActionBarMana(raw);
			if (mana != null) {
				stats.updateMana(mana.current(), mana.max());
				lastManaUpdateMs = MacroClock.nowMs();
				manaUnavailableLogged = false;
			}
			return;
		}
		if (active && stats.onChatMessage(raw)) {
			MacroLogger.get().log("ZEALOT_SUMMONING_EYE total=" + stats.eyes());
		}
	}

	static boolean isStuck(double movedMeters, long elapsedMs, int horizCollisionTicks) {
		return isStuck(movedMeters, elapsedMs, horizCollisionTicks, true);
	}

	static boolean isStuck(double movedMeters, long elapsedMs, int horizCollisionTicks, boolean onGround) {
		if (movedMeters >= STUCK_MIN_MOVE) {
			return false;
		}
		if (horizCollisionTicks >= COLLISION_STUCK_TICKS && movedMeters < COLLISION_STUCK_MAX_MOVE) {
			return true;
		}
		// Never declare time-based stuck while airborne (a single Jump Boost V leap lasts ~1.1 s > 850 ms).
		return onGround && elapsedMs >= STUCK_WINDOW_MS;
	}

	static boolean shouldAbandonUnkillable(ZealotType type, int castsOnTarget, boolean damaged,
			long nowMs, long lastCastMs) {
		return shouldAbandonUnkillable(type, castsOnTarget, damaged, false, nowMs, lastCastMs, lastCastMs);
	}

	static boolean shouldAbandonUnkillable(ZealotType type, int castsOnTarget, boolean damaged,
			boolean shortbowMode, long nowMs, long firstCastMs, long lastCastMs) {
		if (type == null || type == ZealotType.SPECIAL || damaged) {
			return false;
		}
		// On DragSim, normal Zealot/Bruiser name HP stays at 100% until death — never falsely abandon
		// shortbow targets for unchanged HP (rely on SHORTBOW_IN_RANGE_TIMEOUT_MS instead).
		if (shortbowMode) {
			return false;
		}
		return castsOnTarget >= MAX_UNDAMAGED_CASTS_NORMAL
				&& (nowMs - lastCastMs) >= UNKILLABLE_CAST_SETTLE_MS;
	}

	static double approachStopDistance(ZealotType type) {
		return approachStopDistance(type, false, false, 10.0, false);
	}

	static double approachStopDistance(ZealotType type, boolean meleeWeave, boolean onCooldown, double horizDist) {
		return approachStopDistance(type, meleeWeave, onCooldown, horizDist, false);
	}

	static double approachStopDistance(ZealotType type, boolean meleeWeave, boolean onCooldown,
			double horizDist, boolean shortbowMode) {
		if (shortbowMode) {
			return type == ZealotType.SPECIAL ? SPECIAL_BOW_STOP_DIST : BOW_APPROACH_STOP_DIST;
		}
		if (type == ZealotType.SPECIAL) {
			return SPECIAL_MELEE_STOP_DIST;
		}
		if (meleeWeave && onCooldown && horizDist <= MELEE_WEAVE_TRIGGER_DIST) {
			return MELEE_WEAVE_STOP_DIST;
		}
		return NORMAL_APPROACH_STOP_DIST;
	}

	static boolean canSpecialMelee(Candidate target, boolean crosshairOnTarget,
			double angErrDeg, long nowMs, long nextMeleeReadyMs) {
		return canMeleeAttack(target, crosshairOnTarget, angErrDeg, false, nowMs, nextMeleeReadyMs);
	}

	static boolean canMeleeAttack(Candidate target, boolean crosshairOnZealot, double angErrDeg,
			boolean meleeWeaveEnabled, long nowMs, long nextMeleeReadyMs) {
		if (target == null || !target.lineOfSight() || nowMs < nextMeleeReadyMs) {
			return false;
		}
		if (target.type() == ZealotType.SPECIAL) {
			return crosshairOnZealot
					|| (target.distance() <= SPECIAL_MELEE_RANGE && angErrDeg <= SPECIAL_MELEE_AIM_TOLERANCE_DEG);
		}
		if (!meleeWeaveEnabled) {
			return false;
		}
		return crosshairOnZealot
				|| (target.distance() <= MELEE_WEAVE_RANGE && angErrDeg <= MELEE_WEAVE_AIM_TOLERANCE_DEG);
	}

	private String validateSession(Minecraft mc) {
		if (AutomationCoordinator.owner() != AutomationCoordinator.Owner.COMBAT) {
			return "OWNERSHIP_LOST";
		}
		if (mc.player == null || mc.level == null) {
			return "WORLD_LOST";
		}
		if (mc.player != sessionPlayer || mc.level != sessionLevel) {
			return "WORLD_CHANGED";
		}
		if (!mc.player.isAlive()) {
			return "PLAYER_DIED";
		}
		if (mc.screen != null) {
			return "GUI_OPENED";
		}
		ItemStack weapon = mc.player.getInventory().getItem(settings.getWeaponSlot() - 1);
		if (weapon == null || weapon.isEmpty()) {
			return "EMPTY_HAND";
		}
		return null;
	}

	private boolean sessionAlive(Minecraft mc) {
		if (!active || mc == null || mc.player == null || mc.level == null) return false;
		return mc.player == sessionPlayer && mc.level == sessionLevel && mc.player.isAlive();
	}
}
