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
 * Local movement steering, width-aware whisker obstacle avoidance with side hysteresis,
 * slab/stair-friendly 1-block step jumping, cliff/void safety on all paths,
 * run-and-gun WASD projection, and AOTE/AOTV warp safety checks.
 *
 * Foot rays probe at y+0.56 (above Minecraft's 0.6-block auto-step for slabs/stairs),
 * waist/overhang rays at y+1.05, and head rays at y+1.65 across three shoulder offsets
 * (-0.34, 0, +0.34 m).
 */
public final class ZealotSteering {
	private static final double[] WHISKER_ANGLES_DEG = { 28.0, 56.0, 86.0, 118.0 };
	private static final double[] SHOULDER_OFFSETS = { 0.0, -0.34, 0.34 };
	private static final double OBSTACLE_LOOKAHEAD = 3.2;
	private static final double MAX_SAFE_DROP_BLOCKS = 5.0;
	private static final double MIN_WARP_CLEAR_DIST = 4.0;
	/** Covers AOTE (8 m), Strong Dragon AOTE (10 m), and tuned AOTV (12 m). */
	private static final double MAX_WARP_CHECK_DIST = 12.5;
	/** Keep committing to the chosen bypass side while sliding around wide obstacles (ms). */
	private static final long SIDE_COMMIT_MS = 1_600L;

	private int avoidSign; // +1 (right), -1 (left), 0 (none)
	private long avoidCommitUntilMs;

	public record Plan(double steeredYaw, boolean needsJump, boolean pathBlocked) {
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
	 * Verifies solid ground exists ahead along {@code yawDeg} (1.2 m and 2.2 m out across shoulder width).
	 * Used to guard recovery, fallback turns, and warp-wait movement from walking into the void.
	 */
	public static boolean hasSafeGroundAhead(Minecraft mc, double yawDeg) {
		if (mc == null || mc.player == null || mc.level == null) {
			return false;
		}
		return hasSafeGroundAhead(mc.level, mc.player.position(), yawDeg);
	}

	private static boolean hasSafeGroundAhead(ClientLevel level, Vec3 feet, double yawDeg) {
		double rad = Math.toRadians(yawDeg);
		double dx = -Math.sin(rad);
		double dz = Math.cos(rad);
		double rx = -dz;
		double rz = dx;
		for (double d : new double[] { 1.2, 2.2 }) {
			for (double lat : SHOULDER_OFFSETS) {
				double cx = feet.x + dx * d + rx * lat;
				double cz = feet.z + dz * d + rz * lat;
				int bx = (int) Math.floor(cx);
				int by = (int) Math.floor(feet.y + 0.1);
				int bz = (int) Math.floor(cz);
				// Avoid stepping into water/lava pools when walking on dry land
				if (!level.getFluidState(new BlockPos(bx, by, bz)).isEmpty()
						|| !level.getFluidState(new BlockPos(bx, by - 1, bz)).isEmpty()) {
					return false;
				}
				if (!hasGroundBelow(level, cx, feet.y, cz, MAX_SAFE_DROP_BLOCKS)) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * Evaluates obstacles along {@code desiredYaw} and picks the smallest whisker deflection
	 * that avoids solid/overhanging walls and deep cliffs, requesting a jump for 1-block steps.
	 * If every direction leads into a cliff/void, returns {@code pathBlocked = true} so the caller halts.
	 */
	public Plan steerAroundObstacles(Minecraft mc, double desiredYaw, long nowMs) {
		if (mc == null || mc.player == null || mc.level == null) {
			return new Plan(desiredYaw, false, false);
		}
		if (nowMs >= avoidCommitUntilMs) {
			avoidSign = 0;
		}
		LocalPlayer player = mc.player;
		ClientLevel level = mc.level;
		Vec3 feet = player.position();

		Probe direct = probeDirection(level, player, feet, desiredYaw, OBSTACLE_LOOKAHEAD);
		if (direct == Probe.CLEAR) {
			return new Plan(desiredYaw, false, false);
		}
		if (direct == Probe.STEP_UP) {
			return new Plan(desiredYaw, player.onGround(), false);
		}

		double[] offsets = whiskerOffsets(avoidSign);
		for (double offset : offsets) {
			double yaw = RotationMath.wrapDegrees(desiredYaw + offset);
			Probe p = probeDirection(level, player, feet, yaw, OBSTACLE_LOOKAHEAD);
			if (p == Probe.CLEAR || p == Probe.STEP_UP) {
				avoidSign = offset > 0 ? 1 : -1;
				avoidCommitUntilMs = nowMs + SIDE_COMMIT_MS;
				return new Plan(yaw, p == Probe.STEP_UP && player.onGround(), false);
			}
		}

		// Surrounded: pick a cliff-safe retreat direction if one exists; never walk/jump into the void.
		int dir = avoidSign != 0 ? avoidSign : 1;
		for (double offset : new double[] { dir * 115.0, -dir * 115.0, dir * 150.0, -dir * 150.0, 180.0 }) {
			double yaw = RotationMath.wrapDegrees(desiredYaw + offset);
			if (hasSafeGroundAhead(level, feet, yaw)) {
				avoidSign = offset >= 0 ? 1 : -1;
				avoidCommitUntilMs = nowMs + SIDE_COMMIT_MS;
				return new Plan(yaw, false, false);
			}
		}
		return new Plan(desiredYaw, false, true);
	}

	/**
	 * Picks the clearest cliff-safe breakout heading for stuck recovery.
	 * Returns {@link Double#NaN} if every direction has a cliff/void drop so the caller halts safely.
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
			for (double offset : candidates) {
				double yaw = RotationMath.wrapDegrees(blockedYaw + offset);
				Probe p = probeDirection(level, player, feet, yaw, OBSTACLE_LOOKAHEAD);
				if (p == Probe.CLEAR || p == Probe.STEP_UP) {
					avoidSign = offset >= 0 ? 1 : -1;
					avoidCommitUntilMs = nowMs + SIDE_COMMIT_MS * 2L;
					return yaw;
				}
			}
			for (double offset : candidates) {
				double yaw = RotationMath.wrapDegrees(blockedYaw + offset);
				if (hasSafeGroundAhead(level, feet, yaw)) {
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
	 * {@link #MIN_WARP_CLEAR_DIST} blocks of open path and lands above solid ground (not void/cliff)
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
		if (!hasGroundBelow(level, aoteLand.x, aoteLand.y, aoteLand.z, MAX_SAFE_DROP_BLOCKS + 2.0)) {
			return false;
		}
		if (clearDist > 8.5) {
			double farDist = Math.min(11.5, clearDist - 0.8);
			Vec3 farLand = eye.add(dir.scale(farDist));
			if (!hasGroundBelow(level, farLand.x, farLand.y, farLand.z, MAX_SAFE_DROP_BLOCKS + 2.0)) {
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
			double yawDeg, double dist) {
		double rad = Math.toRadians(yawDeg);
		double dx = -Math.sin(rad);
		double dz = Math.cos(rad);
		double rx = -dz;
		double rz = dx;

		if (!hasSafeGroundAhead(level, feet, yawDeg)) {
			return Probe.BLOCKED;
		}

		// Foot ray at y+0.56 ignores <=0.5-block slabs/stairs (auto-stepped by Minecraft) while catching 1-block walls.
		boolean footClear = bandClear(level, player, feet, dx, dz, rx, rz, 0.56, dist);
		boolean waistClear = bandClear(level, player, feet, dx, dz, rx, rz, 1.05, dist);
		boolean headClear = bandClear(level, player, feet, dx, dz, rx, rz, 1.65, dist);
		if (footClear && waistClear && headClear) {
			return Probe.CLEAR;
		}
		if (!footClear && waistClear && headClear) {
			boolean stepClear = bandClear(level, player, feet, dx, dz, rx, rz, 1.25, dist)
					&& bandClear(level, player, feet, dx, dz, rx, rz, 2.25, dist);
			if (stepClear) {
				return Probe.STEP_UP;
			}
		}
		return Probe.BLOCKED;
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
