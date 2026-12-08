package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.MiningCameraSmoothing;
import com.dragsim.macro.client.core.MiningRotationController;
import com.dragsim.macro.client.core.RotationMath;
import com.dragsim.macro.client.mining.MiningBotMouseSteps;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * Humanized camera controller for the Zealot Bot.
 *
 * Uses smooth S-curve speed scaling (fast on large flicks, gentle settle near the target)
 * plus optional mouse-count quantization ({@link MiningBotMouseSteps}) and continuous-angle
 * camera smoothing ({@link MiningCameraSmoothing}), keeping pitch within natural Dragon's Nest bounds.
 */
public final class ZealotAim {
	private static final double DT = MiningRotationController.TICK_DT_SECONDS;
	private static final double MIN_PITCH = -25.0;
	private static final double MAX_PITCH = 35.0;
	/** Proportional settle gain (rad-like deg/s per deg of remaining error). */
	private static final double SETTLE_GAIN = 7.5;
	/** Acceleration cap (deg/s^2) so turns ease smoothly into and out of motion. */
	private static final double MAX_ACCEL_FACTOR = 5.5;

	private final Random random = new Random();
	private double yaw;
	private double pitch;
	private double prevYaw;
	private double prevPitch;
	private double yawVel;
	private double pitchVel;
	private boolean synced;

	public void syncTo(double currentYaw, double currentPitch) {
		this.yaw = currentYaw;
		this.pitch = RotationMath.clamp(currentPitch, -90.0, 90.0);
		this.prevYaw = this.yaw;
		this.prevPitch = this.pitch;
		this.yawVel = 0.0;
		this.pitchVel = 0.0;
		this.synced = true;
	}

	public void reset() {
		synced = false;
		yawVel = 0.0;
		pitchVel = 0.0;
		MiningCameraSmoothing.invalidate(MiningCameraSmoothing.Owner.ZEALOT);
	}

	public double yaw() { return yaw; }
	public double pitch() { return pitch; }
	public double prevYaw() { return prevYaw; }
	public double prevPitch() { return prevPitch; }

	/**
	 * Advances one 50 ms tick toward {@code (targetYaw, targetPitch)} at up to {@code maxSpeedDps}.
	 * Pure math — usable directly in unit tests.
	 */
	public void step(double targetYaw, double targetPitch, double maxSpeedDps) {
		if (!synced) {
			syncTo(targetYaw, targetPitch);
			return;
		}
		prevYaw = yaw;
		prevPitch = pitch;

		double clampedTargetPitch = RotationMath.clamp(targetPitch, MIN_PITCH, MAX_PITCH);
		double yawErr = RotationMath.yawDelta(targetYaw, yaw);
		double pitchErr = clampedTargetPitch - pitch;

		double maxSpeed = Math.max(30.0, maxSpeedDps);
		// Slight per-tick organic speed variation (±6%) so turns aren't metronomic.
		double jitter = 0.94 + random.nextDouble() * 0.12;
		double maxYawSpeed = maxSpeed * jitter;
		double maxPitchSpeed = maxSpeed * 0.55 * jitter;

		double desiredYawVel = RotationMath.clamp(yawErr * SETTLE_GAIN, -maxYawSpeed, maxYawSpeed);
		double desiredPitchVel = RotationMath.clamp(pitchErr * SETTLE_GAIN, -maxPitchSpeed, maxPitchSpeed);

		double maxAccel = maxSpeed * MAX_ACCEL_FACTOR * DT;
		yawVel += RotationMath.clamp(desiredYawVel - yawVel, -maxAccel, maxAccel);
		pitchVel += RotationMath.clamp(desiredPitchVel - pitchVel, -maxAccel, maxAccel);

		double yawStep = yawVel * DT;
		double pitchStep = pitchVel * DT;
		// Never overshoot across the target on the final settling tick.
		if (Math.abs(yawStep) > Math.abs(yawErr) && Math.signum(yawStep) == Math.signum(yawErr)) {
			yawStep = yawErr;
			yawVel = yawErr / DT;
		}
		if (Math.abs(pitchStep) > Math.abs(pitchErr) && Math.signum(pitchStep) == Math.signum(pitchErr)) {
			pitchStep = pitchErr;
			pitchVel = pitchErr / DT;
		}

		yaw += yawStep;
		pitch = RotationMath.clamp(pitch + pitchStep, -90.0, 90.0);
	}

	/** Steps and applies the new angles to the player with optional mouse sensitivity rounding. */
	public void applyToPlayer(Minecraft mc, double targetYaw, double targetPitch,
			double maxSpeedDps, boolean mouseSteps) {
		if (mc == null || mc.player == null) return;
		LocalPlayer player = mc.player;
		if (!synced) {
			syncTo(player.getYRot(), player.getXRot());
		}
		step(targetYaw, targetPitch, maxSpeedDps);

		float appliedYaw;
		float appliedPitch;
		if (mouseSteps && mc.options != null) {
			double sens = mc.options.sensitivity().get();
			appliedYaw = MiningBotMouseSteps.turnYaw(player.getYRot(), yaw, sens);
			appliedPitch = MiningBotMouseSteps.turnPitch(player.getXRot(), pitch, sens);
		} else {
			appliedYaw = player.getYRot() + (float) RotationMath.yawDelta(yaw, player.getYRot());
			appliedPitch = (float) RotationMath.clamp(pitch, -90.0, 90.0);
		}
		player.yRotO = player.getYRot();
		player.xRotO = player.getXRot();
		player.setYRot(appliedYaw);
		player.setXRot(appliedPitch);
		MiningCameraSmoothing.publishZealot(prevYaw, yaw, prevPitch, pitch);
	}
}
