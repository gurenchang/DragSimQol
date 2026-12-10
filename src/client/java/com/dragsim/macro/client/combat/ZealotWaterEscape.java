package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.combat.ZealotPathfinder.Point;
import com.dragsim.macro.client.combat.ZealotPathfinder.WarpPreview;
import com.dragsim.macro.client.core.RotationMath;
import java.util.Random;

/**
 * Pure, unit-testable 2-stage water-escape state machine for the Zealot Bot.
 *
 * Escape flow:
 *   1. Overhang breakout ({@link Phase#ESCAPE_OVERHANG}): if a rock shelf / ceiling sits directly
 *      overhead (e.g. Bruiser Hideout undercut lake banks), release Jump and swim horizontally to
 *      the nearest open-sky water column first.
 *   2. Shallow swim ({@link Phase#SWIM_OUT}): if a 1-block bank is nearby, briefly try swimming out
 *      for free before spending mana; if facing a 2+ block cliff bank, escalate quickly to warp rescue.
 *   3. Stage 1 vertical warp ({@link Phase#WARP_UP_AIM} -> {@link Phase#WARP_UP_WAIT}): switch to
 *      Slot 2 AOTE/AOTV, pre-align yaw toward dry land, aim steeply UP (-84°..-72°), and warp up
 *      above the bank rim (up to 2 upward clicks for very deep pits).
 *   4. Stage 2 horizontal warp ({@link Phase#WARP_HORIZ_AIM}): immediately mid-air after rising
 *      above the bank, pitch horizontally onto verified dry inland ground and fire AOTE/AOTV.
 *   5. Return ({@link Phase#WARP_RETURN}): humanized 3..6 tick delay back to Slot 1 weapon.
 *
 * Includes dry-ground hysteresis so brief 1-tick surface bobbing never resets the escape timer.
 */
public final class ZealotWaterEscape {
	public enum Phase {
		INACTIVE,
		SWIM_OUT,
		ESCAPE_OVERHANG,
		WARP_UP_AIM,
		WARP_UP_WAIT,
		WARP_HORIZ_AIM,
		WARP_RETURN
	}

	public enum Action {
		NONE,
		SELECT_WARP_SLOT,
		CLICK_WARP_UP,
		CLICK_WARP_HORIZ,
		RETURN_WEAPON_SLOT
	}

	/** Snapshot of current world/player conditions fed into {@link #tick}. */
	public record Inputs(
			boolean inWater,
			boolean onDryGround,
			double playerX,
			double playerY,
			double playerZ,
			double playerYaw,
			double playerPitch,
			int overheadClearBlocks,
			boolean canWarpNow,
			boolean holdingWarpSlot,
			Point nearestShore,
			Point openSkyWater,
			double bestUpPitchDeg,
			double bestUpClearDist,
			WarpPreview horizontalPlan,
			long nowMs) {
	}

	/** Output command produced each tick for {@link ZealotController} to execute. */
	public record Output(
			Phase phase,
			Action action,
			double aimYaw,
			double aimPitch,
			boolean unclampedPitch,
			double moveYaw,
			boolean moveActive,
			boolean holdJump,
			WarpPreview visualPreview,
			Point visualGoal,
			boolean finished) {
	}

	static final long SHALLOW_SWIM_GRACE_MS = 850L;
	static final long DEEP_SWIM_GRACE_MS = 350L;
	static final long DRY_AIR_EXIT_MS = 900L;
	static final long UP_AIM_TIMEOUT_MS = 1_500L;
	static final long UP_WAIT_TIMEOUT_MS = 550L;
	static final long HORIZ_AIM_TIMEOUT_MS = 1_400L;
	static final int MIN_OVERHEAD_FOR_UP_WARP = 3;
	static final double MIN_UP_CLEAR_DIST = 3.2;
	static final double UP_TP_CONFIRM_GAIN_Y = 2.0;
	static final int MAX_UP_CLICKS = 2;
	static final int MIN_UP_TO_HORIZ_TICKS = 3;
	static final double UP_AIM_YAW_TOL_DEG = 20.0;
	static final double UP_AIM_PITCH_TOL_DEG = 10.0;
	static final double HORIZ_AIM_TOL_DEG = 14.0;

	private final Random random;
	private Phase phase = Phase.INACTIVE;
	private long startedAtMs;
	private long lastInWaterMs;
	private long stageEnteredAtMs;
	private int waitTicks;
	private int ticksSinceLastClick;
	private int horizMinGapTicks = MIN_UP_TO_HORIZ_TICKS;
	private int upClicksDone;
	private double preWarpY;
	private double lockedUpYaw;
	private double lockedUpPitch = -84.0;
	private WarpPreview lockedHorizPlan;
	/** Keeps Slot 2 selected while briefly swimming out from under an overhang to retry Stage 1 UP warp. */
	private boolean keepWarpSlotHeld;

	public ZealotWaterEscape() {
		this(new Random());
	}

	ZealotWaterEscape(Random random) {
		this.random = random;
	}

	public boolean isActive() {
		return phase != Phase.INACTIVE;
	}

	public boolean isWarpingPhase() {
		return phase == Phase.WARP_UP_AIM || phase == Phase.WARP_UP_WAIT
				|| phase == Phase.WARP_HORIZ_AIM || phase == Phase.WARP_RETURN;
	}

	/** True when Slot 2 should stay selected (active warp stages or overhang retry while holding warp sword). */
	public boolean shouldKeepWarpSlot() {
		return isWarpingPhase() || keepWarpSlotHeld;
	}

	public Phase phase() {
		return phase;
	}

	public void reset() {
		phase = Phase.INACTIVE;
		startedAtMs = 0L;
		lastInWaterMs = 0L;
		stageEnteredAtMs = 0L;
		waitTicks = 0;
		ticksSinceLastClick = 0;
		horizMinGapTicks = MIN_UP_TO_HORIZ_TICKS;
		upClicksDone = 0;
		preWarpY = 0.0;
		lockedUpYaw = 0.0;
		lockedUpPitch = -84.0;
		lockedHorizPlan = null;
		keepWarpSlotHeld = false;
	}

	/** Advances one client tick and returns aim, movement, slot/click, and visualizer commands. */
	public Output tick(Inputs in) {
		long now = in.nowMs();
		if (in.inWater()) {
			lastInWaterMs = now;
		}
		if (phase == Phase.INACTIVE) {
			if (!in.inWater()) {
				return inactiveOutput(in);
			}
			startedAtMs = now;
			lastInWaterMs = now;
			stageEnteredAtMs = now;
			upClicksDone = 0;
			lockedHorizPlan = null;
			phase = in.overheadClearBlocks() < MIN_OVERHEAD_FOR_UP_WARP
					? Phase.ESCAPE_OVERHANG
					: Phase.SWIM_OUT;
		}

		ticksSinceLastClick++;

		return switch (phase) {
			case INACTIVE -> inactiveOutput(in);
			case ESCAPE_OVERHANG -> tickEscapeOverhang(in, now);
			case SWIM_OUT -> tickSwimOut(in, now);
			case WARP_UP_AIM -> tickWarpUpAim(in, now);
			case WARP_UP_WAIT -> tickWarpUpWait(in, now);
			case WARP_HORIZ_AIM -> tickWarpHorizAim(in, now);
			case WARP_RETURN -> tickWarpReturn(in);
		};
	}

	private Output tickEscapeOverhang(Inputs in, long now) {
		if (isConfirmedDryOut(in, now)) {
			if (keepWarpSlotHeld && in.holdingWarpSlot()) {
				enterReturn();
				return new Output(phase, Action.NONE, in.playerYaw(), 0.0, false, in.playerYaw(), false, false, null, null, false);
			}
			reset();
			return finishedOutput(in);
		}
		// Once we've glided out from under the rock shelf into open overhead space, resume swim/warp rescue!
		if (in.overheadClearBlocks() >= MIN_OVERHEAD_FOR_UP_WARP) {
			phase = Phase.SWIM_OUT;
			stageEnteredAtMs = now;
			return tickSwimOut(in, now);
		}

		Point target = in.openSkyWater() != null ? in.openSkyWater() : in.nearestShore();
		double moveYaw = target != null
				? RotationMath.wrapDegrees(RotationMath.targetYaw(target.x() - in.playerX(), target.z() - in.playerZ()))
				: RotationMath.wrapDegrees(in.playerYaw() + 180.0);
		// CRITICAL: When head is jammed directly under a ceiling (overheadClear == 0), do NOT hold Jump!
		// Releasing Jump prevents friction-pinning against the rock underside so we glide out smoothly.
		boolean holdJump = in.overheadClearBlocks() >= 1;
		return new Output(phase, Action.NONE, moveYaw, -6.0, false, moveYaw, true, holdJump, null, target, false);
	}

	private Output tickSwimOut(Inputs in, long now) {
		if (isConfirmedDryOut(in, now)) {
			if (keepWarpSlotHeld && in.holdingWarpSlot()) {
				enterReturn();
				return new Output(phase, Action.NONE, in.playerYaw(), 0.0, false, in.playerYaw(), false, false, null, null, false);
			}
			reset();
			return finishedOutput(in);
		}
		if (in.overheadClearBlocks() < MIN_OVERHEAD_FOR_UP_WARP && in.inWater()) {
			phase = Phase.ESCAPE_OVERHANG;
			stageEnteredAtMs = now;
			return tickEscapeOverhang(in, now);
		}

		Point shore = in.nearestShore();
		double swimYaw = shore != null
				? RotationMath.wrapDegrees(RotationMath.targetYaw(shore.x() - in.playerX(), shore.z() - in.playerZ()))
				: in.playerYaw();

		boolean shallowBank = shore != null && shore.y() <= in.playerY() + 1.15;
		long requiredGrace = shallowBank ? SHALLOW_SWIM_GRACE_MS : DEEP_SWIM_GRACE_MS;
		boolean graceElapsed = keepWarpSlotHeld || (now - startedAtMs) >= requiredGrace;

		if (in.canWarpNow() && graceElapsed && in.bestUpClearDist() >= MIN_UP_CLEAR_DIST) {
			beginWarpUp(in, swimYaw, now);
			return new Output(phase, in.holdingWarpSlot() ? Action.NONE : Action.SELECT_WARP_SLOT,
					lockedUpYaw, lockedUpPitch, true, lockedUpYaw, false, in.inWater(),
					buildUpPreview(in), shore, false);
		}

		// Plain swim-jump toward nearest shore
		return new Output(phase, Action.NONE, swimYaw, -8.0, false, swimYaw, true, true, null, shore, false);
	}

	private void beginWarpUp(Inputs in, double preferredYaw, long now) {
		phase = Phase.WARP_UP_AIM;
		stageEnteredAtMs = now;
		preWarpY = in.playerY();
		keepWarpSlotHeld = true;
		// Vary upward warp angle organically so repeated water rescues never look identical.
		double yawJitter = (random.nextDouble() * 14.0) - 7.0;
		double pitchJitter = (random.nextDouble() * 6.0) - 2.0;
		lockedUpYaw = RotationMath.wrapDegrees(preferredYaw + yawJitter);
		lockedUpPitch = RotationMath.clamp(in.bestUpPitchDeg() + pitchJitter, -86.0, -72.0);
		waitTicks = randRange(1, 3);
		horizMinGapTicks = randRange(MIN_UP_TO_HORIZ_TICKS, 6);
	}

	private Output tickWarpUpAim(Inputs in, long now) {
		if (in.onDryGround() && !in.inWater()) {
			enterReturn();
			return new Output(phase, Action.NONE, in.playerYaw(), 0.0, false, in.playerYaw(), false, false, null, null, false);
		}
		boolean blockedAbove = in.bestUpClearDist() < MIN_UP_CLEAR_DIST
				|| in.overheadClearBlocks() < MIN_OVERHEAD_FOR_UP_WARP;
		boolean timedOut = (now - stageEnteredAtMs) >= UP_AIM_TIMEOUT_MS;
		if (blockedAbove || timedOut) {
			// Still underwater & warp available: stay in Slot 2 and swim out from under the overhang instead of aborting!
			if (in.inWater() && in.canWarpNow()) {
				keepWarpSlotHeld = true;
				phase = Phase.ESCAPE_OVERHANG;
				stageEnteredAtMs = now;
				return tickEscapeOverhang(in, now);
			}
			enterReturn();
			return new Output(phase, Action.NONE, lockedUpYaw, 0.0, false, lockedUpYaw, false, in.inWater(), null, in.nearestShore(), false);
		}

		WarpPreview upVis = buildUpPreview(in);
		if (!in.holdingWarpSlot()) {
			return new Output(phase, Action.SELECT_WARP_SLOT, lockedUpYaw, lockedUpPitch, true,
					lockedUpYaw, false, in.inWater(), upVis, in.nearestShore(), false);
		}
		if (waitTicks > 0) {
			waitTicks--;
			return new Output(phase, Action.NONE, lockedUpYaw, lockedUpPitch, true,
					lockedUpYaw, false, in.inWater(), upVis, in.nearestShore(), false);
		}

		double yawErr = Math.abs(RotationMath.yawDelta(lockedUpYaw, in.playerYaw()));
		double pitchErr = Math.abs(lockedUpPitch - in.playerPitch());
		if (yawErr <= UP_AIM_YAW_TOL_DEG && pitchErr <= UP_AIM_PITCH_TOL_DEG) {
			preWarpY = in.playerY();
			upClicksDone++;
			ticksSinceLastClick = 0;
			phase = Phase.WARP_UP_WAIT;
			stageEnteredAtMs = now;
			return new Output(phase, Action.CLICK_WARP_UP, lockedUpYaw, lockedUpPitch, true,
					lockedUpYaw, false, in.inWater(), upVis, in.nearestShore(), false);
		}

		return new Output(phase, Action.NONE, lockedUpYaw, lockedUpPitch, true,
				lockedUpYaw, false, in.inWater(), upVis, in.nearestShore(), false);
	}

	private Output tickWarpUpWait(Inputs in, long now) {
		boolean roseEnough = in.playerY() >= preWarpY + UP_TP_CONFIRM_GAIN_Y;
		boolean timedOut = (now - stageEnteredAtMs) >= UP_WAIT_TIMEOUT_MS;
		boolean aboveShore = in.nearestShore() != null && in.playerY() >= in.nearestShore().y() + 0.3;

		if (roseEnough || (timedOut && !in.inWater() && aboveShore)) {
			// Check if we're in an extra-deep pit and need a 2nd upward click before horizontal warp
			boolean needSecondUp = in.nearestShore() != null
					&& in.playerY() < in.nearestShore().y() + 0.3
					&& upClicksDone < MAX_UP_CLICKS
					&& in.overheadClearBlocks() >= MIN_OVERHEAD_FOR_UP_WARP
					&& in.bestUpClearDist() >= MIN_UP_CLEAR_DIST
					&& in.canWarpNow();
			if (needSecondUp) {
				phase = Phase.WARP_UP_AIM;
				stageEnteredAtMs = now;
				lockedUpPitch = RotationMath.clamp(in.bestUpPitchDeg() + (random.nextDouble() * 5.0 - 2.0), -86.0, -72.0);
				waitTicks = randRange(3, 5);
				return new Output(phase, Action.NONE, lockedUpYaw, lockedUpPitch, true,
						lockedUpYaw, false, in.inWater(), buildUpPreview(in), in.nearestShore(), false);
			}
			// Proceed immediately to Stage 2: horizontal AOTE onto dry inland ground!
			if (in.horizontalPlan() != null) {
				lockedHorizPlan = in.horizontalPlan();
				phase = Phase.WARP_HORIZ_AIM;
				stageEnteredAtMs = now;
				return tickWarpHorizAim(in, now);
			}
			if (in.inWater() && in.canWarpNow()) {
				keepWarpSlotHeld = true;
				phase = in.overheadClearBlocks() < MIN_OVERHEAD_FOR_UP_WARP ? Phase.ESCAPE_OVERHANG : Phase.SWIM_OUT;
				stageEnteredAtMs = now;
				return phase == Phase.ESCAPE_OVERHANG ? tickEscapeOverhang(in, now) : tickSwimOut(in, now);
			}
			enterReturn();
			return new Output(phase, Action.NONE, lockedUpYaw, 5.0, false, lockedUpYaw, true, false, null, in.nearestShore(), false);
		}

		if (timedOut) {
			if (in.inWater() && in.canWarpNow()) {
				keepWarpSlotHeld = true;
				phase = in.overheadClearBlocks() < MIN_OVERHEAD_FOR_UP_WARP ? Phase.ESCAPE_OVERHANG : Phase.SWIM_OUT;
				stageEnteredAtMs = now;
				return phase == Phase.ESCAPE_OVERHANG ? tickEscapeOverhang(in, now) : tickSwimOut(in, now);
			}
			enterReturn();
			return new Output(phase, Action.NONE, lockedUpYaw, 0.0, false, lockedUpYaw, false, in.inWater(), null, in.nearestShore(), false);
		}

		return new Output(phase, Action.NONE, lockedUpYaw, lockedUpPitch, true,
				lockedUpYaw, false, in.inWater(), buildUpPreview(in), in.nearestShore(), false);
	}

	private Output tickWarpHorizAim(Inputs in, long now) {
		if (in.onDryGround() && !in.inWater()) {
			enterReturn();
			return new Output(phase, Action.NONE, in.playerYaw(), 0.0, false, in.playerYaw(), false, false, null, null, false);
		}
		// Refresh pitch smoothly while falling, without flip-flopping to an opposite shore mid-air
		if (in.horizontalPlan() != null && (lockedHorizPlan == null
				|| Math.abs(RotationMath.yawDelta(in.horizontalPlan().yaw(), lockedHorizPlan.yaw())) <= 28.0)) {
			lockedHorizPlan = in.horizontalPlan();
		}
		boolean timedOut = (now - stageEnteredAtMs) >= HORIZ_AIM_TIMEOUT_MS;
		boolean fellBackWet = in.inWater() && (now - stageEnteredAtMs) >= 650L;
		if (lockedHorizPlan == null || timedOut || fellBackWet) {
			if (in.inWater() && in.canWarpNow()) {
				keepWarpSlotHeld = true;
				upClicksDone = 0;
				lockedHorizPlan = null;
				phase = in.overheadClearBlocks() < MIN_OVERHEAD_FOR_UP_WARP ? Phase.ESCAPE_OVERHANG : Phase.SWIM_OUT;
				stageEnteredAtMs = now;
				return phase == Phase.ESCAPE_OVERHANG ? tickEscapeOverhang(in, now) : tickSwimOut(in, now);
			}
			enterReturn();
			return new Output(phase, Action.NONE, lockedUpYaw, 0.0, false, lockedUpYaw, false, in.inWater(), null, in.nearestShore(), false);
		}

		double aimYaw = lockedHorizPlan.yaw();
		double aimPitch = lockedHorizPlan.pitch();
		Point goal = new Point(lockedHorizPlan.toX(), lockedHorizPlan.toY(), lockedHorizPlan.toZ(), false);

		if (!in.holdingWarpSlot()) {
			return new Output(phase, Action.SELECT_WARP_SLOT, aimYaw, aimPitch, true,
					aimYaw, true, false, lockedHorizPlan, goal, false);
		}

		double yawErr = Math.abs(RotationMath.yawDelta(aimYaw, in.playerYaw()));
		double pitchErr = Math.abs(aimPitch - in.playerPitch());
		if (ticksSinceLastClick >= horizMinGapTicks
				&& yawErr <= HORIZ_AIM_TOL_DEG && pitchErr <= HORIZ_AIM_TOL_DEG) {
			ticksSinceLastClick = 0;
			enterReturn();
			return new Output(phase, Action.CLICK_WARP_HORIZ, aimYaw, aimPitch, true,
					aimYaw, true, false, lockedHorizPlan, goal, false);
		}

		// Drift gently toward the dry landing zone while pitching down onto target
		return new Output(phase, Action.NONE, aimYaw, aimPitch, true,
				aimYaw, true, false, lockedHorizPlan, goal, false);
	}

	private Output tickWarpReturn(Inputs in) {
		double holdYaw = lockedHorizPlan != null ? lockedHorizPlan.yaw() : lockedUpYaw;
		if (--waitTicks > 0) {
			return new Output(phase, Action.NONE, holdYaw, 4.0, false, holdYaw, false, in.inWater(), null, null, false);
		}
		reset();
		return new Output(Phase.INACTIVE, Action.RETURN_WEAPON_SLOT, holdYaw, 4.0, false, holdYaw, false, false, null, null, true);
	}

	private void enterReturn() {
		phase = Phase.WARP_RETURN;
		waitTicks = randRange(3, 6);
	}

	private boolean isConfirmedDryOut(Inputs in, long now) {
		if (in.inWater()) return false;
		if (in.onDryGround()) return true;
		return (now - lastInWaterMs) >= DRY_AIR_EXIT_MS;
	}

	private WarpPreview buildUpPreview(Inputs in) {
		double lift = Math.min(8.0, Math.max(3.0, in.bestUpClearDist() - 0.6));
		double yRad = Math.toRadians(lockedUpYaw);
		double pRad = Math.toRadians(lockedUpPitch);
		double cosP = Math.cos(pRad);
		double tx = in.playerX() - Math.sin(yRad) * cosP * lift;
		double ty = in.playerY() - Math.sin(pRad) * lift;
		double tz = in.playerZ() + Math.cos(yRad) * cosP * lift;
		return new WarpPreview(in.playerX(), in.playerY() + 0.4, in.playerZ(),
				tx, ty, tz, lockedUpYaw, lockedUpPitch, in.bestUpClearDist());
	}

	private Output inactiveOutput(Inputs in) {
		return new Output(Phase.INACTIVE, Action.NONE, in.playerYaw(), in.playerPitch(), false,
				in.playerYaw(), false, false, null, null, false);
	}

	private Output finishedOutput(Inputs in) {
		return new Output(Phase.INACTIVE, Action.NONE, in.playerYaw(), in.playerPitch(), false,
				in.playerYaw(), false, false, null, null, true);
	}

	private int randRange(int minInclusive, int maxInclusive) {
		return minInclusive + random.nextInt(maxInclusive - minInclusive + 1);
	}
}
