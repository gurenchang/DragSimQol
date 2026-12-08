package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.combat.ZealotInputSession.MoveWant;
import com.dragsim.macro.client.core.RotationMath;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Local movement steering, whisker obstacle avoidance, 1-block step jumping,
 * run-and-gun WASD projection, and AOTE warp safety checks.
 */
public final class ZealotSteering {
	private static final double[] WHISKER_OFFSETS_DEG = { 0.0, 28.0, -28.0, 58.0, -58.0, 95.0, -95.0 };
	private static final double OBSTACLE_LOOKAHEAD = 2.4;
	private static final double MAX_SAFE_DROP_BLOCKS = 5.0;
	private static final double MIN_WARP_CLEAR_DIST = 4.0;
	private static final double MAX_WARP_CHECK_DIST = 8.5;

	private ZealotSteering() {
	}

	public record Plan(double steeredYaw, boolean needsJump, boolean pathBlocked) {
	}

	/**
	 * Projects a desired world travel yaw onto WASD + sprint relative to the player's current camera yaw.
	 * Allows run-and-gun movement while turning to throw Flower of Truth without stopping!
	 */
	public static MoveWant wasdForHeading(double desiredMoveYaw, double cameraYaw, boolean jump) {
		double rel = RotationMath.yawDelta(desiredMoveYaw, cameraYaw);
		double abs = Math.abs(rel);
		boolean forward = abs <= 67.5;
		boolean backward = abs >= 112.5;
		boolean right = rel > 22.5 && rel < 157.5;
		boolean left = rel < -22.5 && rel > -157.5;
		// Minecraft only sprints while holding forward (not backward).
		boolean sprint = forward && !backward;
		return new MoveWant(forward, backward, left, right, sprint, jump);
	}

	/**
	 * Evaluates obstacles along {@code desiredYaw} and picks the smallest whisker deflection
	 * that avoids solid walls and deep cliffs, requesting a jump for 1-block steps.
	 */
	public static Plan steerAroundObstacles(Minecraft mc, double desiredYaw) {
		if (mc == null || mc.player == null || mc.level == null) {
			return new Plan(desiredYaw, false, false);
		}
		LocalPlayer player = mc.player;
		ClientLevel level = mc.level;
		Vec3 feet = player.position();

		// Direct path check first: step-up (1 block) is traversable by jumping!
		Probe direct = probeDirection(level, player, feet, desiredYaw, OBSTACLE_LOOKAHEAD);
		if (direct == Probe.CLEAR) {
			return new Plan(desiredYaw, false, false);
		}
		if (direct == Probe.STEP_UP) {
			return new Plan(desiredYaw, player.onGround(), false);
		}

		// Try side whiskers (alternating right/left, smallest angle first) for a clean path.
		for (int i = 1; i < WHISKER_OFFSETS_DEG.length; i++) {
			double yaw = RotationMath.wrapDegrees(desiredYaw + WHISKER_OFFSETS_DEG[i]);
			Probe p = probeDirection(level, player, feet, yaw, OBSTACLE_LOOKAHEAD);
			if (p == Probe.CLEAR) {
				return new Plan(yaw, false, false);
			}
			if (p == Probe.STEP_UP) {
				return new Plan(yaw, player.onGround(), false);
			}
		}
		// Surrounded / pressed into a corner: try jumping while turning away.
		return new Plan(RotationMath.wrapDegrees(desiredYaw + 110.0), player.onGround(), true);
	}

	/**
	 * Verifies that an AOTE right-click teleport along {@code (yaw, pitch)} has at least
	 * {@link #MIN_WARP_CLEAR_DIST} blocks of open path and lands above solid ground (not void/cliff).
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
		// Check landing spot (~1 block before hit or at ~7.5m) has ground below it.
		double landingDist = Math.min(7.5, Math.max(MIN_WARP_CLEAR_DIST - 0.5, clearDist - 0.8));
		Vec3 land = eye.add(dir.scale(landingDist));
		if (!hasGroundBelow(level, land.x, land.y, land.z, MAX_SAFE_DROP_BLOCKS + 2.0)) {
			return false;
		}
		// Ensure teleporting actually moves closer to the goal.
		double curDist = Math.hypot(goalX - player.getX(), goalZ - player.getZ());
		double postDist = Math.hypot(goalX - land.x, goalZ - land.z);
		return postDist + 1.5 < curDist;
	}

	private enum Probe { CLEAR, STEP_UP, BLOCKED }

	private static Probe probeDirection(ClientLevel level, LocalPlayer player, Vec3 feet,
			double yawDeg, double dist) {
		double rad = Math.toRadians(yawDeg);
		double dx = -Math.sin(rad);
		double dz = Math.cos(rad);
		double tx = feet.x + dx * dist;
		double tz = feet.z + dz * dist;

		// Cliff check at ~1.6 blocks ahead (avoid walking off ledges into the void).
		double dropCheckX = feet.x + dx * Math.min(1.6, dist);
		double dropCheckZ = feet.z + dz * Math.min(1.6, dist);
		if (!hasGroundBelow(level, dropCheckX, feet.y, dropCheckZ, MAX_SAFE_DROP_BLOCKS)) {
			return Probe.BLOCKED;
		}

		// Foot-height ray (y + 0.35) and head-height ray (y + 1.55).
		boolean footClear = rayClear(level, player, feet.x, feet.y + 0.35, feet.z, tx, feet.y + 0.35, tz);
		boolean headClear = rayClear(level, player, feet.x, feet.y + 1.55, feet.z, tx, feet.y + 1.55, tz);
		if (footClear && headClear) {
			return Probe.CLEAR;
		}
		// Foot blocked, check if 1-block step up is open (y + 1.25 and y + 2.25).
		if (!footClear) {
			boolean stepClear = rayClear(level, player, feet.x, feet.y + 1.25, feet.z, tx, feet.y + 1.25, tz)
					&& rayClear(level, player, feet.x, feet.y + 2.25, feet.z, tx, feet.y + 2.25, tz);
			if (stepClear) {
				return Probe.STEP_UP;
			}
		}
		return Probe.BLOCKED;
	}

	private static boolean rayClear(ClientLevel level, LocalPlayer player,
			double x1, double y1, double z1, double x2, double y2, double z2) {
		HitResult hit = level.clip(new ClipContext(
				new Vec3(x1, y1, z1), new Vec3(x2, y2, z2),
				ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
		return hit.getType() == HitResult.Type.MISS;
	}

	private static boolean hasGroundBelow(ClientLevel level, double x, double y, double z, double maxDrop) {
		int bx = (int) Math.floor(x);
		int bz = (int) Math.floor(z);
		int startY = (int) Math.floor(y + 0.2);
		int steps = (int) Math.ceil(maxDrop);
		for (int dy = 0; dy <= steps; dy++) {
			BlockPos pos = new BlockPos(bx, startY - dy, bz);
			if (!level.isLoaded(pos)) {
				return false;
			}
			if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) {
				return true;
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
