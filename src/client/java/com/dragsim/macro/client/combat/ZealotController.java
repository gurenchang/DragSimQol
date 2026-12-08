package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.alert.AlertMonitor;
import com.dragsim.macro.client.combat.WeaponLoreParser.AbilityInfo;
import com.dragsim.macro.client.combat.WeaponLoreParser.ManaReading;
import com.dragsim.macro.client.combat.ZealotInputSession.MoveWant;
import com.dragsim.macro.client.combat.ZealotRoamer.Waypoint;
import com.dragsim.macro.client.combat.ZealotTarget.Candidate;
import com.dragsim.macro.client.combat.ZealotTargetSelector.Selection;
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
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * Clean, replay-driven Zealot farming bot built for Slot 1 right-click weapons
 * (e.g. Flower of Truth: 1s CT, 3-target homing bounce) + Slot 2 teleport swords (AOTE/AOTV).
 *
 * Packet discipline: all attacks and teleports are queued on vanilla's {@code keyUse}
 * ({@link KeyMapping#click}) in {@code START_CLIENT_TICK} before {@code handleKeybinds} runs,
 * and movement uses {@link ZealotInputSession} ({@code HeldKeySlot}). Zero raw packets are sent.
 */
public final class ZealotController {
	public enum State { IDLE, ROAMING, ENGAGING, WARPING, RECOVERING }

	private static final double CRUISE_PITCH_DEG = 3.0;
	private static final double WARP_PITCH_DEG = 5.0;
	/** Delay after switching to Slot 2 before clicking warp (observed replay median 99 ms = 2 ticks). */
	private static final int WARP_SWITCH_DELAY_TICKS = 2;
	/** Delay between chained AOTE right-clicks (AOTE cooldown is 100 ms = 2 ticks; add 1-tick margin). */
	private static final int WARP_CHAIN_DELAY_TICKS = 4;
	/** Delay after final warp click before returning to Slot 1 (observed replay median ~250–300 ms). */
	private static final int WARP_RETURN_DELAY_TICKS = 5;
	/** Cooldown between warp bursts so mana and flow stay natural. */
	private static final long WARP_BURST_COOLDOWN_MS = 1_100L;
	/** Stuck detection: net displacement < 1.25 m over 850 ms (prevents ±0.4 m wall pacing from resetting),
	 *  or pressing horizontally into an obstacle for 8+ ticks (400 ms) with < 1.1 m net progress. */
	private static final long STUCK_WINDOW_MS = 850L;
	private static final double STUCK_MIN_MOVE = 1.25;
	private static final int COLLISION_STUCK_TICKS = 8;
	private static final double COLLISION_STUCK_MAX_MOVE = 1.1;
	/** Recovery duration long enough to walk around a 5-block-wide obstacle (e.g. Golem statue). */
	private static final long RECOVERY_DURATION_MS = 950L;
	private static final long RECOVERY_MIN_MS = 350L;
	private static final double RECOVERY_CLEAR_DIST = 4.0;
	/** Abandon non-Special targets that survive 2 consecutive ability casts (e.g. corner-wedged mobs). */
	private static final int MAX_CASTS_ON_NORMAL_TARGET = 2;
	private static final long UNKILLABLE_CAST_SETTLE_MS = 650L;
	private static final long UNKILLABLE_IGNORE_MS = 5_000L;
	/** Give up on a single target if we stayed locked on it for > 6 s without killing it. */
	private static final long TARGET_TIMEOUT_MS = 6_000L;
	/** Give Special Zealots extra chase/finish time so Summoning Eyes aren't dropped. */
	private static final long SPECIAL_TARGET_TIMEOUT_MS = 12_000L;
	/** Stop distance when approaching normal Zealots vs Special Zealots (melee reach). */
	private static final double NORMAL_APPROACH_STOP_DIST = 5.0;
	private static final double SPECIAL_MELEE_STOP_DIST = 2.2;
	/** Fallback center-to-center melee distance when closing on a Special Zealot. */
	private static final double SPECIAL_MELEE_RANGE = 3.8;
	private static final double SPECIAL_MELEE_AIM_TOLERANCE_DEG = 12.0;
	/** Passive ESP scan interval when the bot is idle (ticks). */
	private static final int IDLE_ESP_SCAN_TICKS = 5;

	private static volatile ZealotController instance;

	private final ZealotSettings settings = new ZealotSettings();
	private final ZealotTargetSelector selector = new ZealotTargetSelector();
	private final ZealotRoamer roamer = new ZealotRoamer();
	private final ZealotSteering steering = new ZealotSteering();
	private final ZealotAim aim = new ZealotAim();
	private final ZealotInputSession input = new ZealotInputSession();
	private final ZealotStats stats = new ZealotStats();
	private final Random random = new Random();

	private volatile boolean active;
	private volatile State state = State.IDLE;
	private volatile String stopReason = "-";
	private volatile List<Candidate> lastCandidates = List.of();
	private volatile Candidate currentTarget;

	// Session identity
	private Object sessionPlayer;
	private Object sessionLevel;
	private int idleScanTick;

	// Weapon & cast cadence
	private long lastCastMs;
	private long nextCastJitterMs;
	private long nextSpecialMeleeReadyMs;
	private long lastWeaponCooldownMs = WeaponLoreParser.DEFAULT_WEAPON_COOLDOWN_MS;
	private int targetId = -1;
	private long targetAcquiredAtMs;
	private int castsOnCurrentTarget;
	private final Set<Integer> pendingCastTargets = new HashSet<>();
	private long pendingCastAtMs;

	// Scheduled START_CLIENT_TICK actions (executed before vanilla handleKeybinds)
	private int queuedSlot = -1;
	private boolean queuedUseClick;
	private boolean queuedAttackClick;

	// Warp sub-state machine
	private int warpClicksRemaining;
	private int warpTickCountdown;
	private boolean warpReturning;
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
	public long getWeaponCooldownMs() { return lastWeaponCooldownMs; }

	public long msUntilNextCast(long nowMs) {
		long readyAt = lastCastMs + lastWeaponCooldownMs + nextCastJitterMs;
		return Math.max(0L, readyAt - nowMs);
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
		selector.reset();
		roamer.reset();
		steering.reset();
		aim.syncTo(mc.player.getYRot(), mc.player.getXRot());
		stats.start(now);

		targetId = -1;
		castsOnCurrentTarget = 0;
		currentTarget = null;
		pendingCastTargets.clear();
		lastCastMs = 0L;
		nextCastJitterMs = 0L;
		nextSpecialMeleeReadyMs = 0L;
		lastWeaponCooldownMs = resolveWeaponCooldownMs(weapon);
		queuedSlot = wSlot;
		queuedUseClick = false;
		queuedAttackClick = false;
		warpClicksRemaining = 0;
		warpTickCountdown = 0;
		warpReturning = false;
		lastWarpBurstEndMs = 0L;
		resetStuckBaseline(mc.player, now);
		recoveryUntilMs = 0L;

		MacroLogger.get().log(String.format(Locale.ROOT,
				"ZEALOT_START weaponSlot=%d warpSlot=%d cooldownMs=%d range=%.1f autoWarp=%s",
				settings.getWeaponSlot(), settings.getWarpSlot(), lastWeaponCooldownMs,
				settings.getWeaponRange(), settings.isAutoWarp()));
		MacroNotifications.send(mc, "[DragSim] Zealot Bot ON — Slot " + settings.getWeaponSlot()
				+ (settings.isAutoWarp() ? " + TP Slot " + settings.getWarpSlot() : ""));
		return true;
	}

	public void stop(Minecraft mc, String reason) {
		if (!active) return;
		long now = MacroClock.nowMs();
		active = false;
		state = State.IDLE;
		stopReason = reason == null ? "STOPPED" : reason;
		currentTarget = null;
		targetId = -1;
		pendingCastTargets.clear();
		queuedSlot = -1;
		queuedUseClick = false;
		queuedAttackClick = false;
		warpClicksRemaining = 0;
		warpReturning = false;

		input.releaseAll(mc);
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
		ItemStack weaponStack = player.getInventory().getItem(weaponSlotIdx);
		lastWeaponCooldownMs = resolveWeaponCooldownMs(weaponStack);

		// 1. Scan & select cluster-scored target
		List<Candidate> raw = ZealotTarget.scan(mc, settings);
		Selection sel = selector.select(raw, player.getYRot(), targetId,
				settings.getWeaponRange(), settings.getClusterRadius(), now);
		lastCandidates = Collections.unmodifiableList(sel.evaluated());
		Candidate target = sel.target();

		// Detect if recently cast primary or bounce targets disappeared (killed!)
		if (!pendingCastTargets.isEmpty()) {
			if (now - pendingCastAtMs > 2_500L) {
				pendingCastTargets.clear();
			} else {
				for (Iterator<Integer> it = pendingCastTargets.iterator(); it.hasNext(); ) {
					Entity e = mc.level.getEntity(it.next());
					if (e == null || !e.isAlive()) {
						stats.recordKill();
						it.remove();
					}
				}
			}
		}

		if (target == null) {
			targetId = -1;
			castsOnCurrentTarget = 0;
			currentTarget = null;
		} else {
			long timeoutMs = target.type() == ZealotType.SPECIAL
					? SPECIAL_TARGET_TIMEOUT_MS
					: TARGET_TIMEOUT_MS;
			if (target.entityId() != targetId) {
				targetId = target.entityId();
				targetAcquiredAtMs = now;
				castsOnCurrentTarget = 0;
			} else if (shouldAbandonUnkillable(target.type(), castsOnCurrentTarget, now, lastCastMs)) {
				selector.ignore(target.entityId(), now, UNKILLABLE_IGNORE_MS);
				MacroLogger.get().detail("ZEALOT_TARGET_UNKILLABLE id=" + target.entityId()
						+ " casts=" + castsOnCurrentTarget);
				target = null;
				targetId = -1;
				castsOnCurrentTarget = 0;
			} else if (now - targetAcquiredAtMs > timeoutMs) {
				selector.ignore(target.entityId(), now);
				MacroLogger.get().detail("ZEALOT_TARGET_TIMEOUT id=" + target.entityId());
				target = null;
				targetId = -1;
				castsOnCurrentTarget = 0;
			}
			currentTarget = target;
		}

		// 2. Active warp sub-sequence takes priority over normal movement/casting
		if (state == State.WARPING) {
			tickWarping(mc, player, target, weaponSlotIdx, warpSlotIdx, now);
			return;
		}

		// Ensure we hold the main weapon slot outside of warping
		if (player.getInventory().getSelectedSlot() != weaponSlotIdx) {
			queuedSlot = weaponSlotIdx;
		}

		// 3. Recovery state (clear wide obstacles such as Golem spawn blocks or pillars)
		if (state == State.RECOVERING) {
			double recoveryMoved = Math.hypot(player.getX() - recoveryStartX, player.getZ() - recoveryStartZ);
			boolean clearedEarly = (now - recoveryStartedMs) >= RECOVERY_MIN_MS
					&& recoveryMoved >= RECOVERY_CLEAR_DIST;
			if (now >= recoveryUntilMs || clearedEarly) {
				state = target != null ? State.ENGAGING : State.ROAMING;
				resetStuckBaseline(player, now);
			} else {
				aim.applyToPlayer(mc, recoveryYaw, CRUISE_PITCH_DEG, settings.getTurnSpeedDps(), settings.isMouseSteps());
				MoveWant move = ZealotSteering.wasdForHeading(recoveryYaw, player.getYRot(), player.onGround());
				input.apply(mc, move);
				return;
			}
		}

		// 4. Determine movement goal (target or patrol ring)
		double goalX;
		double goalZ;
		if (target != null) {
			state = State.ENGAGING;
			goalX = target.x();
			goalZ = target.z();
		} else if (settings.isRoamWhenEmpty()) {
			state = State.ROAMING;
			Waypoint wp = roamer.currentWaypoint(player.getX(), player.getY(), player.getZ(),
					player.getYRot(), settings.isTargetBruiser());
			goalX = wp.x();
			goalZ = wp.z();
		} else {
			state = State.ROAMING;
			input.releaseAll(mc);
			return;
		}

		double goalYaw = RotationMath.wrapDegrees(
				RotationMath.targetYaw(goalX - player.getX(), goalZ - player.getZ()));
		double goalHorizDist = Math.hypot(goalX - player.getX(), goalZ - player.getZ());

		// 5. Obstacle-avoiding travel heading (width-aware + side hysteresis)
		ZealotSteering.Plan steer = steering.steerAroundObstacles(mc, goalYaw, now);
		double moveYaw = steer.steeredYaw();

		// 6. Camera target: aim directly at shootable Zealot when ready/nearly ready to cast
		//    (and always keep crosshair locked on Special Zealots for melee follow-ups),
		//    otherwise look naturally along the travel path (smooth Dragon's Nest feel!).
		boolean shootable = target != null && target.lineOfSight()
				&& target.distance() <= settings.getWeaponRange();
		boolean castAlmostReady = now >= lastCastMs + lastWeaponCooldownMs + nextCastJitterMs - 300L;
		double desiredCamYaw;
		double desiredCamPitch;
		if (shootable && (castAlmostReady || target.type() == ZealotType.SPECIAL)) {
			desiredCamYaw = target.yaw();
			desiredCamPitch = target.pitch();
		} else if (target != null && target.distance() <= settings.getWeaponRange() * 1.15 && target.lineOfSight()) {
			desiredCamYaw = target.yaw();
			desiredCamPitch = target.pitch();
		} else {
			desiredCamYaw = moveYaw;
			desiredCamPitch = CRUISE_PITCH_DEG;
		}

		aim.applyToPlayer(mc, desiredCamYaw, desiredCamPitch, settings.getTurnSpeedDps(), settings.isMouseSteps());

		// 7. Run-and-gun movement: keep moving smoothly toward target/roam while aiming!
		//    Close into melee reach for Special Zealots so left-click attacks land reliably.
		double stopDist = target != null ? approachStopDistance(target.type()) : NORMAL_APPROACH_STOP_DIST;
		boolean shouldMove = target == null || target.horizontalDist() > stopDist || !target.lineOfSight();
		if (shouldMove) {
			MoveWant move = ZealotSteering.wasdForHeading(moveYaw, player.getYRot(), steer.needsJump());
			input.apply(mc, move);
			checkStuck(mc, player, target, goalYaw, now);
		} else {
			input.releaseAll(mc);
			resetStuckBaseline(player, now);
		}

		// 8. Fire Slot 1 right-click ability if off cooldown, in range, clear LOS, and aligned
		boolean holdingWeapon = player.getInventory().getSelectedSlot() == weaponSlotIdx;
		double targetAngErr = target != null
				? Math.hypot(Math.abs(RotationMath.yawDelta(target.yaw(), player.getYRot())),
						Math.abs(target.pitch() - player.getXRot()))
				: Double.POSITIVE_INFINITY;
		if (shootable && holdingWeapon
				&& now >= lastCastMs + lastWeaponCooldownMs + nextCastJitterMs
				&& targetAngErr <= settings.getAimToleranceDeg()) {
			queuedUseClick = true;
			lastCastMs = now;
			// Natural +20..+110 ms human cast jitter on top of cooldown
			nextCastJitterMs = 20L + random.nextInt(91);
			pendingCastTargets.clear();
			pendingCastTargets.add(target.entityId());
			double trackRadiusSq = Math.pow(settings.getClusterRadius() + 2.0, 2.0);
			for (Candidate other : sel.evaluated()) {
				if (other.entityId() == target.entityId()) continue;
				double dx = other.x() - target.x();
				double dy = other.y() - target.y();
				double dz = other.z() - target.z();
				if (dx * dx + dy * dy + dz * dz <= trackRadiusSq) {
					pendingCastTargets.add(other.entityId());
				}
			}
			pendingCastAtMs = now;
			castsOnCurrentTarget++;
			stats.recordCast();
			MacroLogger.get().detail(String.format(Locale.ROOT,
					"ZEALOT_CAST id=%d dist=%.1f cluster=%d err=%.1f",
					target.entityId(), target.distance(), target.clusterSize(), targetAngErr));
			return;
		}

		// 8b. For Special Zealots, also send vanilla left-click melee hits once in reach
		if (target != null && holdingWeapon) {
			boolean crosshairOnTarget = mc.crosshairPickEntity != null
					&& mc.crosshairPickEntity.getId() == target.entityId();
			if (canSpecialMelee(target, crosshairOnTarget, targetAngErr, now, nextSpecialMeleeReadyMs)) {
				queuedAttackClick = true;
				nextSpecialMeleeReadyMs = now + 115L + random.nextInt(65);
				pendingCastTargets.add(target.entityId());
				pendingCastAtMs = now;
				MacroLogger.get().detail(String.format(Locale.ROOT,
						"ZEALOT_SPECIAL_MELEE id=%d dist=%.1f err=%.1f crosshair=%s",
						target.entityId(), target.distance(), targetAngErr, crosshairOnTarget));
				return;
			}
		}

		// 9. Trigger Slot 2 AOTE warp burst when goal is far, path ahead is clear, and mana allows
		if (shouldStartWarp(mc, player, goalX, goalZ, goalHorizDist, moveYaw, warpSlotIdx, weaponSlotIdx, now)) {
			int extra = (int) Math.floor((goalHorizDist - settings.getWarpMinDistance()) / 8.0);
			int desiredClicks = Math.max(1, Math.min(settings.getWarpMaxChained(), 1 + extra));
			startWarpBurst(warpSlotIdx, desiredClicks);
		}
	}

	private boolean shouldStartWarp(Minecraft mc, LocalPlayer player, double goalX, double goalZ,
			double goalHorizDist, double moveYaw, int warpSlotIdx, int weaponSlotIdx, long now) {
		if (!settings.isAutoWarp() || warpSlotIdx == weaponSlotIdx) return false;
		if (now - lastWarpBurstEndMs < WARP_BURST_COOLDOWN_MS) return false;
		if (goalHorizDist < settings.getWarpMinDistance()) return false;
		ItemStack warpStack = player.getInventory().getItem(warpSlotIdx);
		if (warpStack == null || warpStack.isEmpty()) return false;
		if (stats.hasMana() && stats.manaCurrent() < settings.getMinManaForWarp()) return false;
		// Only warp once camera is reasonably facing the travel direction
		if (Math.abs(RotationMath.yawDelta(moveYaw, player.getYRot())) > 18.0) return false;
		return ZealotSteering.isWarpSafe(mc, player.getYRot(), WARP_PITCH_DEG, goalX, goalZ);
	}

	private void startWarpBurst(int warpSlotIdx, int clicks) {
		state = State.WARPING;
		queuedSlot = warpSlotIdx;
		warpClicksRemaining = Math.max(1, clicks);
		warpTickCountdown = WARP_SWITCH_DELAY_TICKS;
		warpReturning = false;
		MacroLogger.get().detail("ZEALOT_WARP_START clicks=" + warpClicksRemaining);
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
			goalX = wp.x();
			goalZ = wp.z();
		}
		double desiredYaw = RotationMath.wrapDegrees(
				RotationMath.targetYaw(goalX - player.getX(), goalZ - player.getZ()));
		aim.applyToPlayer(mc, desiredYaw, WARP_PITCH_DEG, settings.getTurnSpeedDps(), settings.isMouseSteps());
		// Keep forward sprint momentum smoothly during warp burst
		input.apply(mc, ZealotSteering.wasdForHeading(desiredYaw, player.getYRot(), false));

		if (warpTickCountdown > 0) {
			warpTickCountdown--;
			return;
		}
		if (warpReturning) {
			queuedSlot = weaponSlotIdx;
			warpReturning = false;
			lastWarpBurstEndMs = now;
			state = target != null ? State.ENGAGING : State.ROAMING;
			resetStuckBaseline(player, now);
			return;
		}
		// Abort remaining chained warps if we are already close enough or the path ahead is no longer safe
		double dist = Math.hypot(goalX - player.getX(), goalZ - player.getZ());
		if (warpClicksRemaining <= 0 || dist < settings.getWeaponRange() * 0.72
				|| !ZealotSteering.isWarpSafe(mc, player.getYRot(), WARP_PITCH_DEG, goalX, goalZ)) {
			warpClicksRemaining = 0;
			warpReturning = true;
			warpTickCountdown = WARP_RETURN_DELAY_TICKS;
			return;
		}
		if (player.getInventory().getSelectedSlot() != warpSlotIdx) {
			queuedSlot = warpSlotIdx;
			warpTickCountdown = 1;
			return;
		}
		AlertMonitor.expectTeleport();
		queuedUseClick = true;
		stats.recordWarp();
		warpClicksRemaining--;
		if (warpClicksRemaining > 0) {
			warpTickCountdown = WARP_CHAIN_DELAY_TICKS;
		} else {
			warpReturning = true;
			warpTickCountdown = WARP_RETURN_DELAY_TICKS;
		}
	}

	private void checkStuck(Minecraft mc, LocalPlayer player, Candidate target, double goalYaw, long now) {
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
		if (!isStuck(moved, now - stuckRefMs, horizCollisionTicks)) {
			return;
		}
		// Stuck! Pick clearest breakout heading around the obstacle and skip blocked target/waypoint.
		if (target != null && target.type() != ZealotType.SPECIAL) {
			selector.ignore(target.entityId(), now);
			targetId = -1;
			castsOnCurrentTarget = 0;
			currentTarget = null;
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
				"ZEALOT_STUCK_RECOVERY yaw=%.1f moved=%.2f hcol=%d", recoveryYaw, moved, colTicks));
	}

	private void resetStuckBaseline(LocalPlayer player, long now) {
		stuckRefX = player.getX();
		stuckRefZ = player.getZ();
		stuckRefMs = now;
		horizCollisionTicks = 0;
	}

	static boolean isStuck(double movedMeters, long elapsedMs, int horizCollisionTicks) {
		if (movedMeters >= STUCK_MIN_MOVE) {
			return false;
		}
		if (horizCollisionTicks >= COLLISION_STUCK_TICKS && movedMeters < COLLISION_STUCK_MAX_MOVE) {
			return true;
		}
		return elapsedMs >= STUCK_WINDOW_MS;
	}

	static boolean shouldAbandonUnkillable(ZealotType type, int castsOnTarget, long nowMs, long lastCastMs) {
		if (type == null || type == ZealotType.SPECIAL) {
			return false;
		}
		return castsOnTarget >= MAX_CASTS_ON_NORMAL_TARGET
				&& (nowMs - lastCastMs) >= UNKILLABLE_CAST_SETTLE_MS;
	}

	/** Server game/action-bar message hook: tracks live Mana and Summoning Eye drops. */
	public void onGameMessage(String raw, boolean overlay) {
		if (raw == null || raw.isEmpty()) return;
		if (overlay) {
			ManaReading mana = WeaponLoreParser.parseActionBarMana(raw);
			if (mana != null) {
				stats.updateMana(mana.current(), mana.max());
			}
			return;
		}
		if (active && stats.onChatMessage(raw)) {
			MacroLogger.get().log("ZEALOT_SUMMONING_EYE total=" + stats.eyes());
		}
	}

	static double approachStopDistance(ZealotType type) {
		return type == ZealotType.SPECIAL ? SPECIAL_MELEE_STOP_DIST : NORMAL_APPROACH_STOP_DIST;
	}

	static boolean canSpecialMelee(Candidate target, boolean crosshairOnTarget,
			double angErrDeg, long nowMs, long nextMeleeReadyMs) {
		if (target == null || target.type() != ZealotType.SPECIAL || !target.lineOfSight()) {
			return false;
		}
		if (nowMs < nextMeleeReadyMs) {
			return false;
		}
		if (crosshairOnTarget) {
			return true;
		}
		return target.distance() <= SPECIAL_MELEE_RANGE && angErrDeg <= SPECIAL_MELEE_AIM_TOLERANCE_DEG;
	}

	private long resolveWeaponCooldownMs(ItemStack stack) {
		long override = settings.getWeaponCooldownOverrideMs();
		if (override > 0) return override;
		AbilityInfo info = WeaponLoreParser.readItem(stack);
		return info.cooldownMs() > 0 ? info.cooldownMs() : WeaponLoreParser.DEFAULT_WEAPON_COOLDOWN_MS;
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
