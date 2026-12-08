package com.dragsim.macro.client.render;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * Shared world-to-GUI-screen projection utility using Minecraft's {@code Camera.getViewRotationProjectionMatrix}.
 * Replaces the duplicated projection math previously scattered across overlays.
 */
public final class ScreenProjection {
	private static final float MIN_W = 1.0E-3F;

	private ScreenProjection() {
	}

	/**
	 * Projects a world-space point into GUI coordinates, writing {@code (guiX, guiY)} into {@code out[0..1]}.
	 * Returns {@code false} if the point is behind the camera or non-finite. Zero allocations.
	 */
	public static boolean projectInto(Matrix4f viewProjection, Vector4f scratch,
			double wx, double wy, double wz, Vec3 cam, int guiW, int guiH, double[] out) {
		scratch.set((float) (wx - cam.x), (float) (wy - cam.y), (float) (wz - cam.z), 1.0F);
		viewProjection.transform(scratch);
		if (scratch.w <= MIN_W || !Float.isFinite(scratch.w)) {
			return false;
		}
		float ndcX = scratch.x / scratch.w;
		float ndcY = scratch.y / scratch.w;
		if (!Float.isFinite(ndcX) || !Float.isFinite(ndcY)) {
			return false;
		}
		out[0] = (ndcX + 1.0F) * 0.5 * guiW;
		out[1] = (1.0F - ndcY) * 0.5 * guiH;
		return true;
	}

	/**
	 * Projects a world-space point into GUI coordinates and also writes NDC depth {@code z / w} into {@code out[2]}.
	 * Returns {@code false} if behind the camera or non-finite. Zero allocations.
	 */
	public static boolean projectWithDepthInto(Matrix4f viewProjection, Vector4f scratch,
			double wx, double wy, double wz, Vec3 cam, int guiW, int guiH, double[] out) {
		scratch.set((float) (wx - cam.x), (float) (wy - cam.y), (float) (wz - cam.z), 1.0F);
		viewProjection.transform(scratch);
		if (scratch.w <= MIN_W || !Float.isFinite(scratch.w)) {
			return false;
		}
		float ndcX = scratch.x / scratch.w;
		float ndcY = scratch.y / scratch.w;
		float ndcZ = scratch.z / scratch.w;
		if (!Float.isFinite(ndcX) || !Float.isFinite(ndcY) || !Float.isFinite(ndcZ)) {
			return false;
		}
		out[0] = (ndcX + 1.0F) * 0.5 * guiW;
		out[1] = (1.0F - ndcY) * 0.5 * guiH;
		out[2] = ndcZ;
		return true;
	}
}
