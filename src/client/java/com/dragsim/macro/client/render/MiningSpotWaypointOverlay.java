package com.dragsim.macro.client.render;

import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.gui.GuiTheme;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * Fixed waypoints on the best Mining Bot spots, found from the replays' chunk data: the standing position that
 * reaches the most visible target blocks with the 4.5 block reach. The points sit on block edges where that
 * reaches more, like a player standing at the edge.
 * <ul>
 *   <li>Amethyst Block: (-673.0, -6, -300.0), the user's pick as the spot with the most amethyst (2026-11-04).
 *       Before: (-718.0, 1, -308.0), 49 blocks in reach of y <= 5 in the replays (2026-10-28).</li>
 *   <li>Crying Obsidian (2026-10-29): (-608.0, 161, -318.7), 59 blocks. A spot with 70, (-766.7, 74, -237.7), is
 *       inside a sealed pocket of obsidian and end stone, so it was skipped.</li>
 * </ul>
 *
 * Each draws a player-sized box where to stand, a beam up from it and a label (name, distance), all through terrain
 * ({@link WorldRender#LINES_SEE_THROUGH} / {@link WorldRender#QUADS_SEE_THROUGH}). Fades out on the last blocks of
 * the approach and is gone once you stand there. Shown in recording mode too (user's choice, 2026-10-28), each behind
 * its own toggle.
 */
public final class MiningSpotWaypointOverlay implements HudElement {
	record Spot(String name, double x, double y, double z, BooleanSupplier enabled) {
	}

	static final List<Spot> SPOTS = List.of(
			new Spot("Amethyst", -673.0, -6.0, -300.0, () -> MacroConfig.get().amethystWaypoint),
			new Spot("Crying Obsidian", -608.0, 161.0, -318.7, () -> MacroConfig.get().cryingObsidianWaypoint));

	/** Hidden within this distance; fully visible from {@link #FADE_END} on. */
	static final double HIDE_WITHIN = 2.0;
	static final double FADE_END = 8.0;
	/** Player hitbox: where to stand. */
	private static final double HALF_WIDTH = 0.3;
	private static final double HEIGHT = 1.8;
	private static final double BEAM_HEIGHT = 40.0;
	private static final double LABEL_RISE = 2.4;

	private final double[] box = new double[6];
	private final double[][] corners = new double[8][3];
	private final double[] spotAlphas = new double[SPOTS.size()];
	private final Matrix4f viewProjection = new Matrix4f();
	private final Vector4f projOut = new Vector4f();
	private final double[] projScreen = new double[2];

	/** 0 when standing on the point, 1 from {@link #FADE_END} away. */
	static double alpha(double distance) {
		return Math.max(0.0, Math.min(1.0, (distance - HIDE_WITHIN) / (FADE_END - HIDE_WITHIN)));
	}

	private static boolean showing(Minecraft mc) {
		return mc.player != null && mc.level != null && !mc.options.hideGui;
	}

	private static double distanceTo(Vec3 pos, Spot spot) {
		double dx = spot.x() - pos.x, dy = spot.y() - pos.y, dz = spot.z() - pos.z;
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
		Minecraft mc = Minecraft.getInstance();
		if (!showing(mc)) return;
		Camera camera = mc.gameRenderer.getMainCamera();
		camera.getViewRotationProjectionMatrix(viewProjection);
		Vec3 camPos = camera.position();
		Vec3 playerPos = mc.player.position();
		int guiW = mc.getWindow().getGuiScaledWidth();
		int guiH = mc.getWindow().getGuiScaledHeight();
		Font font = mc.font;
		for (Spot spot : SPOTS) {
			if (!spot.enabled().getAsBoolean()) continue;
			double distance = distanceTo(playerPos, spot);
			double alpha = alpha(distance);
			if (alpha <= 0) continue;
			if (!ScreenProjection.projectInto(viewProjection, projOut, spot.x(), spot.y() + LABEL_RISE, spot.z(),
					camPos, guiW, guiH, projScreen)) {
				continue;
			}
			WorldRender.drawWaypointLabel(g, font, projScreen[0], projScreen[1],
					spot.name(), GuiTheme.ACCENT_BRIGHT, distance, (int) Math.round(255 * alpha));
		}
	}

	/** Stand boxes and beams. Call from a level render event with a pose stack and buffer source. */
	public void renderWorld(LevelRenderContext ctx) {
		Minecraft mc = Minecraft.getInstance();
		if (!showing(mc)) return;
		Vec3 cam = ctx.levelState().cameraRenderState.pos;
		if (cam == null) return;
		Vec3 playerPos = mc.player.position();
		boolean anyVisible = false;
		for (int i = 0; i < SPOTS.size(); i++) {
			Spot spot = SPOTS.get(i);
			double alpha = spot.enabled().getAsBoolean() ? alpha(distanceTo(playerPos, spot)) : 0.0;
			spotAlphas[i] = alpha;
			if (alpha > 0) anyVisible = true;
		}
		if (!anyVisible) return;

		float base = mc.getWindow().getAppropriateLineWidth();
		PoseStack.Pose pose = ctx.poseStack().last();
		MultiBufferSource.BufferSource buffers = ctx.bufferSource();

		VertexConsumer quads = buffers.getBuffer(WorldRender.QUADS_SEE_THROUGH);
		for (int i = 0; i < SPOTS.size(); i++) {
			double alpha = spotAlphas[i];
			if (alpha <= 0) continue;
			setSpotCorners(SPOTS.get(i), cam);
			WorldRender.drawBoxFaces(quads, pose, corners, WorldRender.argb(GuiTheme.ACCENT, 0x40 * alpha));
		}
		buffers.endBatch(WorldRender.QUADS_SEE_THROUGH);

		VertexConsumer line = buffers.getBuffer(WorldRender.LINES_SEE_THROUGH);
		for (int i = 0; i < SPOTS.size(); i++) {
			double alpha = spotAlphas[i];
			if (alpha <= 0) continue;
			Spot spot = SPOTS.get(i);
			setSpotCorners(spot, cam);
			WorldRender.drawBoxEdges(line, pose, corners,
					WorldRender.argb(GuiTheme.ACCENT_BRIGHT, 0xE0 * alpha), base * 1.4F);
			double px = spot.x() - cam.x, pz = spot.z() - cam.z;
			WorldRender.segment(line, pose, px, spot.y() + HEIGHT - cam.y, pz,
					px, spot.y() + BEAM_HEIGHT - cam.y, pz,
					WorldRender.argb(GuiTheme.ACCENT, 0x90 * alpha), base * 1.6F);
		}
		buffers.endBatch(WorldRender.LINES_SEE_THROUGH);
	}

	private void setSpotCorners(Spot spot, Vec3 cam) {
		box[0] = spot.x() - HALF_WIDTH;
		box[1] = spot.y();
		box[2] = spot.z() - HALF_WIDTH;
		box[3] = spot.x() + HALF_WIDTH;
		box[4] = spot.y() + HEIGHT;
		box[5] = spot.z() + HALF_WIDTH;
		WorldRender.setBoxCorners(corners, box, 0.0, cam);
	}
}
