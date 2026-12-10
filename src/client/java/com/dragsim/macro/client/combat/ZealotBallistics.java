package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.RotationMath;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Exact Minecraft arrow ballistics, moving-target velocity lead, distance-scaled hitbox aim tolerances,
 * and curved-arc clearance checks for Death Bow / Shortbow combat.
 *
 * Physics constants verified directly from DragSim replay ({@code ClientboundAddEntityPacket} LpVec3):
 *   - Initial launch speed: exactly 3.000 blocks/tick (60.0 m/s)
 *   - Gravity: 0.05 blocks/tick²
 *   - Air drag: 0.99 / tick
 */
public final class ZealotBallistics {
	static final double ARROW_SPEED_BPT = 3.0;
	static final double ARROW_GRAVITY_BPT2 = 0.05;
	static final double ARROW_DRAG = 0.99;
	/** Slightly conservative velocity lead factor so sudden Zealot direction turns don't over-lead. */
	private static final double VELOCITY_LEAD_FACTOR = 0.78;
	/** Cap mob horizontal speed to reject server teleport / chunk-entry spikes. */
	private static final double MAX_MOB_SPEED_BPT = 0.45;
	/** Effective Enderman hitbox half-width & half-height including arrow collision radius. */
	private static final double ENDERMAN_HALF_WIDTH = 0.55;
	private static final double ENDERMAN_HALF_HEIGHT = 1.15;

	public record AimSolution(
			double yawDeg,
			double pitchDeg,
			double flightTicks,
			double leadX,
			double leadZ) {
	}

	private ZealotBallistics() {
	}

	/**
	 * Solves the exact launch {@code (yawDeg, pitchDeg)} to hit a moving target at {@code (targetX, targetAimY, targetZ)}
	 * with velocity {@code (targetVx, targetVz)} blocks/tick using iterative Minecraft arrow integration.
	 */
	public static AimSolution solveArrowAim(
			double eyeX, double eyeY, double eyeZ,
			double targetX, double targetAimY, double targetZ,
			double targetVx, double targetVz) {
		double vx = RotationMath.clamp(Double.isFinite(targetVx) ? targetVx : 0.0, -MAX_MOB_SPEED_BPT, MAX_MOB_SPEED_BPT);
		double vz = RotationMath.clamp(Double.isFinite(targetVz) ? targetVz : 0.0, -MAX_MOB_SPEED_BPT, MAX_MOB_SPEED_BPT);

		double rawDx = targetX - eyeX;
		double rawDz = targetZ - eyeZ;
		double rawHoriz = Math.hypot(rawDx, rawDz);
		double estTicks = estimateFlightTicks(rawHoriz, 1.0);

		// Two-pass lead refinement so flight time matches the predicted intercept distance.
		double leadX = targetX + vx * estTicks * VELOCITY_LEAD_FACTOR;
		double leadZ = targetZ + vz * estTicks * VELOCITY_LEAD_FACTOR;
		double dx = leadX - eyeX;
		double dy = targetAimY - eyeY;
		double dz = leadZ - eyeZ;
		double horiz = Math.hypot(dx, dz);
		estTicks = estimateFlightTicks(horiz, 1.0);
		leadX = targetX + vx * estTicks * VELOCITY_LEAD_FACTOR;
		leadZ = targetZ + vz * estTicks * VELOCITY_LEAD_FACTOR;
		dx = leadX - eyeX;
		dz = leadZ - eyeZ;
		horiz = Math.hypot(dx, dz);

		double yawDeg = RotationMath.wrapDegrees(RotationMath.targetYaw(dx, dz));
		if (horiz < 1.2) {
			double directPitch = RotationMath.targetPitch(dy, Math.max(0.05, horiz));
			return new AimSolution(yawDeg, directPitch, Math.max(0.5, horiz / ARROW_SPEED_BPT), leadX, leadZ);
		}

		// Iterative exact arrow simulation (positive theta = aiming upward in radians)
		double theta = Math.atan2(dy, horiz);
		double finalTicks = estTicks;
		for (int iter = 0; iter < 4; iter++) {
			double[] sim = simulateToHoriz(theta, horiz);
			double simY = sim[0];
			finalTicks = sim[1];
			double errY = simY - dy;
			if (Math.abs(errY) < 0.015) {
				break;
			}
			theta -= Math.atan2(errY, horiz);
			theta = RotationMath.clamp(theta, Math.toRadians(-75.0), Math.toRadians(75.0));
		}

		// Minecraft pitch: negative is UP, positive is DOWN.
		double pitchDeg = RotationMath.clamp(-Math.toDegrees(theta), -75.0, 75.0);
		return new AimSolution(yawDeg, pitchDeg, finalTicks, leadX, leadZ);
	}

	/**
	 * Distance-scaled yaw tolerance for non-homing arrows against a 0.6 m wide Enderman hitbox.
	 * Prevents wide misses at 20..35 m while staying snappy at close range.
	 */
	public static double bowYawToleranceDeg(double horizDist, double maxSettingTolDeg) {
		double d = Math.max(2.0, horizDist);
		double hitboxHalfDeg = Math.toDegrees(Math.atan2(ENDERMAN_HALF_WIDTH, d)) + 0.75;
		return RotationMath.clamp(hitboxHalfDeg, 1.5, Math.max(1.5, maxSettingTolDeg));
	}

	/**
	 * Distance-scaled pitch tolerance for non-homing arrows against a 2.9 m tall Enderman hitbox.
	 */
	public static double bowPitchToleranceDeg(double horizDist, double maxSettingTolDeg) {
		double d = Math.max(2.0, horizDist);
		double hitboxHalfDeg = Math.toDegrees(Math.atan2(ENDERMAN_HALF_HEIGHT, d)) + 0.85;
		return RotationMath.clamp(hitboxHalfDeg, 2.2, Math.max(2.2, maxSettingTolDeg));
	}

	/**
	 * Verifies the simulated curved arrow trajectory has unobstructed clearance to the target
	 * (catches cave ceilings / pillars / hills along the parabolic arc).
	 */
	public static boolean hasBallisticClearance(ClientLevel level, LocalPlayer player,
			Vec3 eye, AimSolution sol, double targetDist) {
		if (level == null || player == null || eye == null || sol == null) {
			return false;
		}
		double yRad = Math.toRadians(sol.yawDeg());
		double theta = Math.toRadians(-sol.pitchDeg());
		double cosT = Math.cos(theta);
		double vx = -Math.sin(yRad) * cosT * ARROW_SPEED_BPT;
		double vy = Math.sin(theta) * ARROW_SPEED_BPT;
		double vz = Math.cos(yRad) * cosT * ARROW_SPEED_BPT;

		int totalTicks = Math.max(1, Math.min(24, (int) Math.ceil(sol.flightTicks())));
		Vec3 prev = eye;
		double px = eye.x;
		double py = eye.y;
		double pz = eye.z;
		int checkEvery = totalTicks <= 4 ? 1 : Math.max(2, totalTicks / 4);
		double margin = 0.65;
		double travelled = 0.0;

		for (int tick = 1; tick <= totalTicks; tick++) {
			px += vx;
			py += vy;
			pz += vz;
			vx *= ARROW_DRAG;
			vy = vy * ARROW_DRAG - ARROW_GRAVITY_BPT2;
			vz *= ARROW_DRAG;
			travelled = eye.distanceTo(new Vec3(px, py, pz));

			boolean isLast = tick == totalTicks || travelled >= targetDist - margin;
			if (isLast || tick % checkEvery == 0) {
				Vec3 cur = new Vec3(px, py, pz);
				HitResult hit = level.clip(new ClipContext(
						prev, cur, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
				if (hit.getType() != HitResult.Type.MISS) {
					double hitDistFromEye = eye.distanceTo(hit.getLocation());
					if (hitDistFromEye < targetDist - margin) {
						return false;
					}
				}
				prev = cur;
				if (isLast) {
					break;
				}
			}
		}
		return true;
	}

	/** Simulates vanilla Minecraft arrow integration until horizontal distance reaches {@code targetHoriz}. */
	static double[] simulateToHoriz(double thetaRad, double targetHoriz) {
		double vh = ARROW_SPEED_BPT * Math.cos(thetaRad);
		double vy = ARROW_SPEED_BPT * Math.sin(thetaRad);
		if (vh <= 0.05) {
			return new double[] { 0.0, 20.0 };
		}
		double x = 0.0;
		double y = 0.0;
		for (int tick = 1; tick <= 32; tick++) {
			double nx = x + vh;
			double ny = y + vy;
			if (nx >= targetHoriz) {
				double frac = (targetHoriz - x) / Math.max(1e-6, nx - x);
				double interpY = y + (ny - y) * frac;
				double interpT = (tick - 1) + frac;
				return new double[] { interpY, interpT };
			}
			x = nx;
			y = ny;
			vh *= ARROW_DRAG;
			vy = vy * ARROW_DRAG - ARROW_GRAVITY_BPT2;
		}
		return new double[] { y, 32.0 };
	}

	private static double estimateFlightTicks(double horizDist, double cosPitch) {
		double v0 = ARROW_SPEED_BPT * Math.max(0.35, cosPitch);
		double arg = 1.0 - (0.01 * horizDist) / v0;
		double t = arg > 0.08 ? -Math.log(arg) / 0.01 : horizDist / v0;
		return RotationMath.clamp(t, 0.5, 22.0);
	}
}
