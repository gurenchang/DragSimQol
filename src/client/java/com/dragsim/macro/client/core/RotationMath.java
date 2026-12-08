package com.dragsim.macro.client.core;

/**
 * Pure-Java yaw/pitch and scalar math utility (Single Source of Truth across all macros).
 *
 * Yaw convention (Minecraft / Mojang):
 *   targetYaw   = degrees(atan2(dz, dx)) - 90   (equivalently degrees(atan2(-dx, dz)))
 *   targetPitch = -degrees(atan2(dy, horizontalDist))
 *
 * Deliberately free of Minecraft classes so pure unit tests and all subsystems share one implementation.
 */
public final class RotationMath {
	private RotationMath() {
	}

	/** Normalizes an angle in degrees to {@code [-180, 180)}. */
	public static double wrapDegrees(double degrees) {
		double v = degrees % 360.0;
		if (v >= 180.0) {
			v -= 360.0;
		}
		if (v < -180.0) {
			v += 360.0;
		}
		return v;
	}

	public static double targetYaw(double dx, double dz) {
		return Math.toDegrees(Math.atan2(dz, dx)) - 90.0;
	}

	public static double targetPitch(double dy, double horizontalDist) {
		return -Math.toDegrees(Math.atan2(dy, horizontalDist));
	}

	/** Shortest signed yaw delta from {@code currentYaw} to {@code targetYaw} in {@code [-180, 180)}. */
	public static double yawDelta(double targetYaw, float currentYaw) {
		return wrapDegrees(targetYaw - currentYaw);
	}

	/** Shortest signed yaw delta from {@code currentYaw} to {@code targetYaw} in {@code [-180, 180)}. */
	public static double yawDelta(double targetYaw, double currentYaw) {
		return wrapDegrees(targetYaw - currentYaw);
	}

	/** Signed pitch difference ({@code targetPitch - currentPitch}). */
	public static double pitchDelta(double targetPitch, float currentPitch) {
		return targetPitch - currentPitch;
	}

	public static double rotationDifference(double yawDelta, double pitchDelta) {
		return Math.hypot(yawDelta, pitchDelta);
	}

	/** Hermite smoothstep on {@code t} clamped to {@code [0, 1]}. */
	public static double smoothstep01(double t) {
		double x = clamp(t, 0.0, 1.0);
		return x * x * (3.0 - 2.0 * x);
	}

	public static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}
}
