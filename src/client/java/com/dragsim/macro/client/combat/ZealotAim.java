package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.MiningCameraSmoothing;
import com.dragsim.macro.client.core.RotationMath;
import com.dragsim.macro.client.mining.MiningBotHandTremor;
import com.dragsim.macro.client.mining.MiningBotMouseSteps;
import com.dragsim.macro.client.mining.MiningBotRotation;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * Humanized camera controller for the Zealot Bot backed by {@link MiningBotRotation}
 * (quintic minimum-jerk S-curve with distance-scaled flick velocity, curved path, and landing settle)
 * plus {@link MiningBotHandTremor} (output-only hand wobble) and {@link MiningBotMouseSteps}.
 *
 * Syncs automatically if the player's actual view changes externally (server rotation/TP or mouse move)
 * so the bot never snaps back in a single tick.
 */
public final class ZealotAim {
	static final double MIN_PITCH = -55.0;
	static final double MAX_PITCH = 55.0;
	/** Output-only hand tremor base amplitude (deg). */
	private static final double TREMOR_AMOUNT_DEG = 0.18;
	/** View divergence beyond this (deg) means server or player turned the camera externally. */
	static final double EXTERNAL_CHANGE_DEG = 1.5;

	private final MiningBotRotation rotation = new MiningBotRotation();
	private final MiningBotHandTremor tremor = new MiningBotHandTremor();

	private double prevYaw;
	private double prevPitch;
	private double yaw;
	private double pitch;
	private double lastAppliedYaw;
	private double lastAppliedPitch;
	private boolean synced;
	private boolean hasApplied;

	public void syncTo(double currentYaw, double currentPitch) {
		double clampedPitch = RotationMath.clamp(currentPitch, -90.0, 90.0);
		rotation.sync(currentYaw, clampedPitch);
		tremor.reset();
		this.yaw = currentYaw;
		this.pitch = clampedPitch;
		this.prevYaw = currentYaw;
		this.prevPitch = clampedPitch;
		this.lastAppliedYaw = currentYaw;
		this.lastAppliedPitch = clampedPitch;
		this.synced = true;
		this.hasApplied = true;
	}

	/** Releases camera smoothing ownership so manual mouse movement works immediately. */
	public void releaseCamera() {
		synced = false;
		hasApplied = false;
		tremor.reset();
		MiningCameraSmoothing.invalidate(MiningCameraSmoothing.Owner.ZEALOT);
	}

	public void reset() {
		releaseCamera();
	}

	public double yaw() { return yaw; }
	public double pitch() { return pitch; }
	public double prevYaw() { return prevYaw; }
	public double prevPitch() { return prevPitch; }

	/**
	 * Checks whether {@code (actualYaw, actualPitch)} diverged externally from our last applied view
	 * (e.g. server rotation/TP or player mouse move). If so, re-syncs internal state and returns the delta.
	 */
	double syncIfExternalChange(double actualYaw, double actualPitch) {
		if (!synced || !hasApplied) {
			syncTo(actualYaw, actualPitch);
			return 0.0;
		}
		double dYaw = RotationMath.yawDelta(actualYaw, lastAppliedYaw);
		double dPitch = actualPitch - lastAppliedPitch;
		double delta = Math.hypot(dYaw, dPitch);
		if (delta > EXTERNAL_CHANGE_DEG) {
			syncTo(actualYaw, actualPitch);
			return delta;
		}
		return 0.0;
	}

	/**
	 * Advances one 50 ms tick toward {@code (targetYaw, targetPitch)} using minimum-jerk planning.
	 * {@code speedDps} is the reference average speed for a 30° turn (large flicks scale up to 2.5x).
	 * Pure math — usable directly in unit tests.
	 */
	public void step(double targetYaw, double targetPitch, double speedDps) {
		step(targetYaw, targetPitch, speedDps, false);
	}

	public void step(double targetYaw, double targetPitch, double speedDps, boolean withTremor) {
		step(targetYaw, targetPitch, speedDps, withTremor, MIN_PITCH, MAX_PITCH);
	}

	/** Advances one tick with explicit pitch clamp bounds (used by steep upward water-rescue warps). */
	public void step(double targetYaw, double targetPitch, double speedDps, boolean withTremor,
			double minPitch, double maxPitch) {
		if (!synced) {
			syncTo(targetYaw, targetPitch);
			return;
		}
		prevYaw = yaw;
		prevPitch = pitch;

		double clampedTargetPitch = RotationMath.clamp(targetPitch, minPitch, maxPitch);
		MiningBotRotation.Angles planned = rotation.update(targetYaw, clampedTargetPitch, Math.max(40.0, speedDps));
		double speedPerTick = Math.hypot(
				planned.yaw() - rotation.previousYaw(),
				planned.pitch() - rotation.previousPitch());
		MiningBotHandTremor.Offset wobble = tremor.update(withTremor, TREMOR_AMOUNT_DEG, speedPerTick);

		yaw = planned.yaw() + wobble.yaw();
		pitch = RotationMath.clamp(planned.pitch() + wobble.pitch(), -90.0, 90.0);
		lastAppliedYaw = yaw;
		lastAppliedPitch = pitch;
		hasApplied = true;
	}

	/** Steps and applies the new angles to the player with standard combat pitch clamping [-55°, +55°]. */
	public void applyToPlayer(Minecraft mc, double targetYaw, double targetPitch,
			double speedDps, boolean mouseSteps) {
		applyToPlayer(mc, targetYaw, targetPitch, speedDps, mouseSteps, MIN_PITCH, MAX_PITCH);
	}

	/** Steps and applies angles with full vertical pitch range [-89°, +89°] (for vertical water-rescue warps). */
	public void applyToPlayerUnclampedPitch(Minecraft mc, double targetYaw, double targetPitch,
			double speedDps, boolean mouseSteps) {
		applyToPlayer(mc, targetYaw, targetPitch, speedDps, mouseSteps, -89.0, 89.0);
	}

	private void applyToPlayer(Minecraft mc, double targetYaw, double targetPitch,
			double speedDps, boolean mouseSteps, double minPitch, double maxPitch) {
		if (mc == null || mc.player == null) return;
		LocalPlayer player = mc.player;
		double externalDelta = syncIfExternalChange(player.getYRot(), player.getXRot());
		if (externalDelta >= 8.0) {
			MacroLogger.get().log(String.format(Locale.ROOT,
					"ZEALOT_VIEW_EXTERNAL_SYNC delta=%.1f yaw=%.1f pitch=%.1f",
					externalDelta, player.getYRot(), player.getXRot()));
		}

		step(targetYaw, targetPitch, speedDps, true, minPitch, maxPitch);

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
		lastAppliedYaw = appliedYaw;
		lastAppliedPitch = appliedPitch;
		hasApplied = true;
		MiningCameraSmoothing.publishZealot(prevYaw, yaw, prevPitch, pitch);
	}
}
