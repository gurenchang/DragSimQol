package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.combat.ZealotInputSession.MoveWant;
import com.dragsim.macro.client.combat.ZealotPathfinder.Point;
import com.dragsim.macro.client.combat.ZealotPathfinder.WorldView;
import com.dragsim.macro.client.core.RotationMath;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Local movement steering, width-aware whisker obstacle avoidance with side hysteresis,
 * Jump-Boost-aware step jumping with water/void landing-zone guards, mid-air water braking,
 * cliff/void safety on all paths, run-and-gun WASD projection, and AOTE/AOTV warp safety checks.
 *
 * Foot rays probe at y+0.56 (above Minecraft's 0.6-block auto-step for slabs/stairs),
 * waist/overhang rays at y+1.05, and head rays at y+1.65 across three shoulder offsets
 * (-0.34, 0, +0.34 m).
 */
public final class ZealotSteering {
	private static final double[] WHISKER_ANGLES_DEG = { 28.0, 56.0, 86.0, 118.0 };
	private static final double[] SHOULDER_OFFSETS = { 0.0, -0.34, 0.34 };
	private static final double OBSTACLE_LOOKAHEAD = 3.2;
	/** Only trigger 1-block step-up jumps when the step is close (avoids premature Jump Boost overshoots). */
	static final double STEP_UP_LOOKAHEAD = 1.65;
	private static final double MAX_SAFE_DROP_BLOCKS = 5.0;
	/** Deeper downward fluid/void scan while airborne (covers Jump Boost V +5.1 m apex over sunken lakes). */
	private static final double AIRBORNE_MAX_DROP_BLOCKS = 11.0;
	private static final double MIN_WARP_CLEAR_DIST = 4.0;
	/** Covers AOTE (8 m), Strong Dragon AOTE (10 m), and tuned AOTV (12 m). */
	private static final double MAX_WARP_CHECK_DIST = 12.5;
	/** Keep committing to the chosen bypass side while sliding around wide obstacles (ms). */
	private static final long SIDE_COMMIT_MS = 1_600L;

	private int avoidSign; // +1 (right), -1 (left), 0 (none)
	private long avoidCommitUntilMs;

	public record Plan(double steeredYaw, boolean needsJump, boolean pathBlocked, boolean suppressSprint) {
		public Plan(double steeredYaw, boolean needsJump, boolean pathBlocked) {
			this(steeredYaw, needsJump, pathBlocked, false);
		}
	}

	public void reset() {
		avoidSign = 0;
		avoidCommitUntilMs = 0L;
	}

	/**
	 * Projects a desired world travel yaw onto WASD + sprint relative to the player's current camera yaw.
	 * Allows run-and-gun movement while turning to throw Flower of Truth without stopping.
	 */
	public static MoveWant wasdForHeading(double desiredMoveYaw, double cameraYaw, boolean jump) {
		return wasdForHeading(desiredMoveYaw, cameraYaw, jump, true);
	}

	public static MoveWant wasdForHeading(double desiredMoveYaw, double cameraYaw, boolean jump, boolean allowSprint) {
		double rel = RotationMath.yawDelta(desiredMoveYaw, cameraYaw);
		double abs = Math.abs(rel);
		boolean forward = abs <= 67.5;
		boolean backward = abs >= 112.5;
		boolean right = rel > 22.5 && rel < 157.5;
		boolean left = rel < -22.5 && rel > -157.5;
		// Minecraft only sprints while holding forward (not backward).
		boolean sprint = allowSprint && forward && !backward;
		return new MoveWant(forward, backward, left, right, sprint, jump);
	}

	/** Reads the player's active Jump Boost level (0 = none, 5 = Jump Boost V). */
	public static int jumpBoostLevel(LocalPlayer player) {
		if (player == null) return 0;
		MobEffectInstance inst = player.getEffect(MobEffects.JUMP_BOOST);
		return inst != null ? Math.max(0, inst.getAmplifier() + 1) : 0;
	}

	/**
	 * Estimates horizontal jump flight distance (blocks) from Jump Boost level and horizontal speed.
	 * Jump Boost V (v0 = 0.92, ~21 ticks air) at DragSim speed travels ~5.5..7.5 m horizontally.
	 */
	public static double estimateJumpHorizReach(int jumpBoostLevel, double horizSpeedPerTick) {
		double airtimeTicks;
		if (jumpBoostLevel <= 0) {
			airtimeTicks = 12.0;
		} else {
			double v0 = 0.42 + 0.1 * jumpBoostLevel;
			airtimeTicks = (2.0 * v0 / 0.08) * 0.92;
		}
		double speed = Math.max(0.24, horizSpeedPerTick);
		return RotationMath.clamp(speed * airtimeTicks * 0.88, 3.0, 8.0);
	}

	/**
	 * Returns ordered whisker offset angles (deg) preferring the committed avoidance side
	 * so the bot smoothly wraps around wide obstacles instead of ping-ponging left/right.
	 */
	static double[] whiskerOffsets(int committedSign) {
		double[] out = new double[WHISKER_ANGLES_DEG.length * 2];
		int idx = 0;
		if (committedSign != 0) {
			double primary = committedSign > 0 ? 1.0 : -1.0;
			for (double a : WHISKER_ANGLES_DEG) {
				out[idx++] = primary * a;
			}
			for (double a : WHISKER_ANGLES_DEG) {
				out[idx++] = -primary * a;
			}
		} else {
			for (double a : WHISKER_ANGLES_DEG) {
				out[idx++] = a;
				out[idx++] = -a;
			}
		}
		return out;
	}

	/**
	 * Verifies dry solid ground exists ahead along {@code yawDeg} (1.2 m and 2.2 m out across shoulder width).
	 * Uses deeper fluid/void scanning while airborne so Jump Boost peaks still detect sunken water pools.
	 */
	public static boolean hasSafeGroundAhead(Minecraft mc, double yawDeg) {
		if (mc == null || mc.player == null || mc.level == null) {
			return false;
		}
		double maxDrop = mc.player.onGround() ? MAX_SAFE_DROP_BLOCKS : AIRBORNE_MAX_DROP_BLOCKS;
		return hasSafeGroundAhead(mc.level, mc.player.position(), yawDeg, maxDrop);
	}

	private static boolean hasSafeGroundAhead(ClientLevel level, Vec3 feet, double yawDeg, double maxDrop) {
		double rad = Math.toRadians(yawDeg);
		double dx = -Math.sin(rad);
		double dz = Math.cos(rad);
		double rx = -dz;
		double rz = dx;
		for (double d : new double[] { 1.2, 2.2 }) {
			for (double lat : SHOULDER_OFFSETS) {
				double cx = feet.x + dx * d + rx * lat;
				double cz = feet.z + dz * d + rz * lat;
				if (!hasDryGroundBelow(level, cx, feet.y, cz, maxDrop)) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * Checks whether jumping along {@code yawDeg} will land on dry solid ground across the projected
	 * Jump Boost horizontal arc (prevents leaping over narrow dry banks into Bruiser Hideout water pools).
	 */
	public static boolean isJumpLandingSafe(Minecraft mc, double yawDeg) {
		if (mc == null || mc.player == null || mc.level == null) {
			return false;
		}
		LocalPlayer player = mc.player;
		double reach = estimateJumpHorizReach(jumpBoostLevel(player), player.getDeltaMovement().horizontalDistance());
		return isJumpLandingSafe(mc.level, player, player.position(), yawDeg, reach);
	}

	/** Pure WorldView jump-landing safety check for unit tests. */
	public static boolean isJumpLandingSafe(WorldView world, double px, double py, double pz,
			double yawDeg, double jumpReach) {
		double rad = Math.toRadians(yawDeg);
		double dx = -Math.sin(rad);
		double dz = Math.cos(rad);
		double rx = -dz;
		double rz = dx;
		int maxStep = Math.max(2, (int) Math.ceil(jumpReach));
		for (int step = 2; step <= maxStep; step++) {
			double d = Math.min(jumpReach, step);
			// Stop checking past a solid vertical wall that would halt forward flight at jump height
			int wallX = (int) Math.floor(px + dx * d);
			int wallZ = (int) Math.floor(pz + dz * d);
			int wallY = (int) Math.floor(py + 2.2);
			if (world.isLoaded(wallX, wallY, wallZ) && world.blockHeight(wallX, wallY, wallZ) > 0.55) {
				break;
			}
			for (double lat : SHOULDER_OFFSETS) {
				double cx = px + dx * d + rx * lat;
				double cz = pz + dz * d + rz * lat;
				if (!ZealotPathfinder.hasDryGroundBelow(world, cx, py + 1.5, cz, (int) Math.ceil(MAX_SAFE_DROP_BLOCKS + 4.0))) {
					return false;
				}
			}
		}
		return true;
	}

	private static boolean isJumpLandingSafe(ClientLevel level, LocalPlayer player, Vec3 feet,
			double yawDeg, double jumpReach) {
		double rad = Math.toRadians(yawDeg);
		double dx = -Math.sin(rad);
		double dz = Math.cos(rad);
		double rx = -dz;
		double rz = dx;
		// Clip jump-height ray against any tall wall that would stop horizontal flight early
		Vec3 arcStart = new Vec3(feet.x, feet.y + 2.1, feet.z);
		Vec3 arcEnd = new Vec3(feet.x + dx * jumpReach, feet.y + 2.1, feet.z + dz * jumpReach);
		HitResult wallHit = level.clip(new ClipContext(
				arcStart, arcEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
		double checkDist = wallHit.getType() == HitResult.Type.MISS
				? jumpReach
				: Math.max(1.8, arcStart.distanceTo(wallHit.getLocation()) - 0.35);

		int maxStep = Math.max(2, (int) Math.ceil(checkDist));
		for (int step = 2; step <= maxStep; step++) {
			double d = Math.min(checkDist, step);
			for (double lat : SHOULDER_OFFSETS) {
				double cx = feet.x + dx * d + rx * lat;
				double cz = feet.z + dz * d + rz * lat;
				if (!hasDryGroundBelow(level, cx, feet.y + 1.8, cz, MAX_SAFE_DROP_BLOCKS + 4.0)) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * Mid-air water/void guard: while airborne, checks whether forward flight or current velocity leads
	 * over water/void (scanning 11 blocks down). If so, returns an air-brake or pull-back-to-shore
	 * {@link MoveWant}; returns {@code null} when airborne ground ahead is safe.
	 */
	public static MoveWant computeAirborneSafetyMove(Minecraft mc, double desiredYaw, double cameraYaw) {
		if (mc == null || mc.player == null || mc.level == null || mc.player.onGround()) {
			return null;
		}
		LocalPlayer player = mc.player;
		ClientLevel level = mc.level;
		Vec3 feet = player.position();
		Vec3 vel = player.getDeltaMovement();
		double hSpeed = Math.hypot(vel.x, vel.z);
		double checkYaw = hSpeed > 0.08
				? RotationMath.wrapDegrees(RotationMath.targetYaw(vel.x, vel.z))
				: desiredYaw;

		boolean aheadSafe = hasDryPathAirborne(level, feet, checkYaw)
				&& hasDryPathAirborne(level, feet, desiredYaw);
		if (aheadSafe) {
			return null;
		}

		// Still over dry ground right beneath us -> brake opposite travel to drop onto the dry rim!
		if (hasDryGroundBelow(level, feet.x, feet.y, feet.z, AIRBORNE_MAX_DROP_BLOCKS)) {
			double brakeYaw = RotationMath.wrapDegrees(checkYaw + 180.0);
			return wasdForHeading(brakeYaw, cameraYaw, false, false);
		}

		// Already drifted out over water while mid-air -> pull straight back toward the nearest dry bank!
		Point shore = ZealotPathfinder.findNearestDryLand(mc, 10);
		if (shore != null) {
			double pullYaw = RotationMath.wrapDegrees(
					RotationMath.targetYaw(shore.x() - feet.x, shore.z() - feet.z));
			return wasdForHeading(pullYaw, cameraYaw, false, false);
		}
		double brakeYaw = RotationMath.wrapDegrees(checkYaw + 180.0);
		return wasdForHeading(brakeYaw, cameraYaw, false, false);
	}

	private static boolean hasDryPathAirborne(ClientLevel level, Vec3 feet, double yawDeg) {
		double rad = Math.toRadians(yawDeg);
		double dx = -Math.sin(rad);
		double dz = Math.cos(rad);
		double rx = -dz;
		double rz = dx;
		for (double d : new double[] { 1.0, 2.0, 3.2 }) {
			for (double lat : SHOULDER_OFFSETS) {
				if (!hasDryGroundBelow(level, feet.x + dx * d + rx * lat, feet.y,
						feet.z + dz * d + rz * lat, AIRBORNE_MAX_DROP_BLOCKS)) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * Evaluates obstacles along {@code desiredYaw} and picks the smallest whisker deflection
	 * that avoids solid/overhanging walls, deep cliffs, and water-overshoot jumps.
	 * If every direction leads into water/cliff/void, returns {@code pathBlocked = true} so the caller halts.
	 */
	public Plan steerAroundObstacles(Minecraft mc, double desiredYaw, long nowMs) {
		if (mc == null || mc.player == null || mc.level == null) {
			return new Plan(desiredYaw, false, false, false);
		}
		if (nowMs >= avoidCommitUntilMs) {
			avoidSign = 0;
		}
		LocalPlayer player = mc.player;
		ClientLevel level = mc.level;
		Vec3 feet = player.position();
		double maxDrop = player.onGround() ? MAX_SAFE_DROP_BLOCKS : AIRBORNE_MAX_DROP_BLOCKS;
		double jumpReach = estimateJumpHorizReach(jumpBoostLevel(player), player.getDeltaMovement().horizontalDistance());

		Probe direct = probeDirection(level, player, feet, desiredYaw, OBSTACLE_LOOKAHEAD, maxDrop);
		if (direct == Probe.CLEAR) {
			return new Plan(desiredYaw, false, false, false);
		}
		if (direct == Probe.STEP_UP) {
			if (!player.onGround()) {
				return new Plan(desiredYaw, false, false, false);
			}
			if (isJumpLandingSafe(level, player, feet, desiredYaw, jumpReach)) {
				return new Plan(desiredYaw, true, false, false);
			}
			// Jumping straight along desiredYaw would overshoot into water/void! Try safe whiskers first.
		}

		double[] offsets = whiskerOffsets(avoidSign);
		// Pass 1: prefer flat CLEAR whiskers or STEP_UP whiskers with a verified dry jump landing
		for (double offset : offsets) {
			double yaw = RotationMath.wrapDegrees(desiredYaw + offset);
			Probe p = probeDirection(level, player, feet, yaw, OBSTACLE_LOOKAHEAD, maxDrop);
			if (p == Probe.CLEAR) {
				avoidSign = offset > 0 ? 1 : -1;
				avoidCommitUntilMs = nowMs + SIDE_COMMIT_MS;
				return new Plan(yaw, false, false, false);
			}
			if (p == Probe.STEP_UP && (!player.onGround() || isJumpLandingSafe(level, player, feet, yaw, jumpReach))) {
				avoidSign = offset > 0 ? 1 : -1;
				avoidCommitUntilMs = nowMs + SIDE_COMMIT_MS;
				return new Plan(yaw, player.onGround(), false, false);
			}
		}

		// If direct STEP_UP had immediate dry ground at the step lip [1.0..1.8 m], allow a cautious no-sprint hop
		// (mid-air water brake will halt horizontal flight onto the dry lip before reaching the water!).
		if (direct == Probe.STEP_UP && player.onGround()
				&& isImmediateStepLipDry(level, feet, desiredYaw)) {
			return new Plan(desiredYaw, true, false, true);
		}

		// Surrounded: pick a cliff/water-safe retreat direction if one exists; never walk/jump into the void.
		int dir = avoidSign != 0 ? avoidSign : 1;
		for (double offset : new double[] { dir * 115.0, -dir * 115.0, dir * 150.0, -dir * 150.0, 180.0 }) {
			double yaw = RotationMath.wrapDegrees(desiredYaw + offset);
			if (hasSafeGroundAhead(level, feet, yaw, maxDrop)) {
				avoidSign = offset >= 0 ? 1 : -1;
				avoidCommitUntilMs = nowMs + SIDE_COMMIT_MS;
				return new Plan(yaw, false, false, false);
			}
		}
		return new Plan(desiredYaw, false, true, false);
	}

	private static boolean isImmediateStepLipDry(ClientLevel level, Vec3 feet, double yawDeg) {
		double rad = Math.toRadians(yawDeg);
		double dx = -Math.sin(rad);
		double dz = Math.cos(rad);
		for (double d : new double[] { 1.1, 1.7 }) {
			if (!hasDryGroundBelow(level, feet.x + dx * d, feet.y + 1.5, feet.z + dz * d, MAX_SAFE_DROP_BLOCKS)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Picks the clearest cliff/water-safe breakout heading for stuck recovery.
	 * Returns {@link Double#NaN} if every direction has a cliff/water/void drop so the caller halts safely.
	 */
	public double findBreakoutYaw(Minecraft mc, double blockedYaw, long nowMs) {
		int preferred = avoidSign != 0 ? -avoidSign : 1;
		double[] candidates = {
				preferred * 88.0, preferred * 125.0,
				-preferred * 88.0, -preferred * 125.0,
				180.0
		};
		if (mc != null && mc.player != null && mc.level != null) {
			LocalPlayer player = mc.player;
			ClientLevel level = mc.level;
			Vec3 feet = player.position();
			double maxDrop = player.onGround() ? MAX_SAFE_DROP_BLOCKS : AIRBORNE_MAX_DROP_BLOCKS;
			for (double offset : candidates) {
				double yaw = RotationMath.wrapDegrees(blockedYaw + offset);
				Probe p = probeDirection(level, player, feet, yaw, OBSTACLE_LOOKAHEAD, maxDrop);
				if (p == Probe.CLEAR || p == Probe.STEP_UP) {
					avoidSign = offset >= 0 ? 1 : -1;
					avoidCommitUntilMs = nowMs + SIDE_COMMIT_MS * 2L;
					return yaw;
				}
			}
			for (double offset : candidates) {
				double yaw = RotationMath.wrapDegrees(blockedYaw + offset);
				if (hasSafeGroundAhead(level, feet, yaw, maxDrop)) {
					avoidSign = offset >= 0 ? 1 : -1;
					avoidCommitUntilMs = nowMs + SIDE_COMMIT_MS * 2L;
					return yaw;
				}
			}
		}
		return Double.NaN;
	}

	/**
	 * Verifies that an AOTE/AOTV teleport along the player's actual {@code (yaw, pitch)} has at least
	 * {@link #MIN_WARP_CLEAR_DIST} blocks of open path and lands above dry solid ground (not water/void/cliff)
	 * at both AOTE (~8 m) and AOTV (~12 m) ranges.
	 */
	public static boolean isWarpSafe(Minecraft mc, double yaw, double pitch, double goalX, double goalZ) {
		if (mc == null || mc.player == null || mc.level == null) {
			return false;
		}
		LocalPlayer player = mc.player;
		ClientLevel level = mc.level;
		Vec3 eye = player.getEyePosition();
		Vec3 dir = directionVector(yaw, pitch);
		Vec3 far = eye.add(dir.scale(MAX_WARP_CHECK_DIST));

		HitResult hit = level.clip(new ClipContext(
				eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
		double clearDist = hit.getType() == HitResult.Type.MISS
				? MAX_WARP_CHECK_DIST
				: eye.distanceTo(hit.getLocation());
		if (clearDist < MIN_WARP_CLEAR_DIST) {
			return false;
		}
		// Check landing ground at ~7.5 m (AOTE) and also ~11.5 m (Strong Dragon / tuned AOTV) if open that far.
		double aoteDist = Math.min(7.5, Math.max(MIN_WARP_CLEAR_DIST - 0.5, clearDist - 0.8));
		Vec3 aoteLand = eye.add(dir.scale(aoteDist));
		if (!hasDryGroundBelow(level, aoteLand.x, aoteLand.y, aoteLand.z, MAX_SAFE_DROP_BLOCKS + 2.0)) {
			return false;
		}
		if (clearDist > 8.5) {
			double farDist = Math.min(11.5, clearDist - 0.8);
			Vec3 farLand = eye.add(dir.scale(farDist));
			if (!hasDryGroundBelow(level, farLand.x, farLand.y, farLand.z, MAX_SAFE_DROP_BLOCKS + 2.0)) {
				return false;
			}
		}
		// Ensure teleporting actually moves closer to the goal.
		double curDist = Math.hypot(goalX - player.getX(), goalZ - player.getZ());
		double postDist = Math.hypot(goalX - aoteLand.x, goalZ - aoteLand.z);
		return postDist + 1.5 < curDist;
	}

	private enum Probe { CLEAR, STEP_UP, BLOCKED }

	private static Probe probeDirection(ClientLevel level, LocalPlayer player, Vec3 feet,
			double yawDeg, double dist, double maxDrop) {
		double rad = Math.toRadians(yawDeg);
		double dx = -Math.sin(rad);
		double dz = Math.cos(rad);
		double rx = -dz;
		double rz = dx;

		if (!hasSafeGroundAhead(level, feet, yawDeg, maxDrop)) {
			return Probe.BLOCKED;
		}

		// Waist & head look 3.2 m ahead for smooth wall/overhang avoidance; foot looks 1.65 m ahead so
		// 1-block steps don't trigger premature Jump Boost leaps 3 blocks early.
		boolean waistClear = bandClear(level, player, feet, dx, dz, rx, rz, 1.05, dist);
		boolean headClear = bandClear(level, player, feet, dx, dz, rx, rz, 1.65, dist);
		if (!waistClear || !headClear) {
			return Probe.BLOCKED;
		}
		boolean footNearClear = bandClear(level, player, feet, dx, dz, rx, rz, 0.56, STEP_UP_LOOKAHEAD);
		if (footNearClear) {
			return Probe.CLEAR;
		}
		boolean stepClear = bandClear(level, player, feet, dx, dz, rx, rz, 1.25, STEP_UP_LOOKAHEAD + 0.5)
				&& bandClear(level, player, feet, dx, dz, rx, rz, 2.25, STEP_UP_LOOKAHEAD + 0.5);
		return stepClear ? Probe.STEP_UP : Probe.BLOCKED;
	}

	private static boolean bandClear(ClientLevel level, LocalPlayer player, Vec3 feet,
			double dx, double dz, double rx, double rz, double yOffset, double dist) {
		double y = feet.y + yOffset;
		for (double lat : SHOULDER_OFFSETS) {
			double sx = feet.x + rx * lat;
			double sz = feet.z + rz * lat;
			if (!rayClear(level, player, sx, y, sz, sx + dx * dist, y, sz + dz * dist)) {
				return false;
			}
		}
		return true;
	}

	private static boolean rayClear(ClientLevel level, LocalPlayer player,
			double x1, double y1, double z1, double x2, double y2, double z2) {
		HitResult hit = level.clip(new ClipContext(
				new Vec3(x1, y1, z1), new Vec3(x2, y2, z2),
				ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
		return hit.getType() == HitResult.Type.MISS;
	}

	/**
	 * Scans downward from {@code y} up to {@code maxDrop} blocks and returns {@code true} ONLY if
	 * dry solid ground is reached BEFORE any water/lava fluid or unloaded chunk.
	 */
	public static boolean hasDryGroundBelow(ClientLevel level, double x, double y, double z, double maxDrop) {
		int bx = (int) Math.floor(x);
		int bz = (int) Math.floor(z);
		int startY = (int) Math.floor(y + 0.2);
		int steps = (int) Math.ceil(maxDrop);
		for (int dy = 0; dy <= steps; dy++) {
			BlockPos pos = new BlockPos(bx, startY - dy, bz);
			if (!level.isLoaded(pos)) {
				return false;
			}
			if (!level.getFluidState(pos).isEmpty()) {
				return false;
			}
			if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) {
				return level.getFluidState(pos.above()).isEmpty();
			}
		}
		return false;
	}

	private static Vec3 directionVector(double yawDeg, double pitchDeg) {
		double yRad = Math.toRadians(yawDeg);
		double pRad = Math.toRadians(pitchDeg);
		double cosP = Math.cos(pRad);
		return new Vec3(-Math.sin(yRad) * cosP, -Math.sin(pRad), Math.cos(yRad) * cosP);
	}
}
