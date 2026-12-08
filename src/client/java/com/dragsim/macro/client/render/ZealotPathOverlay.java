package com.dragsim.macro.client.render;

import com.dragsim.macro.client.combat.ZealotController;
import com.dragsim.macro.client.combat.ZealotPathfinder.PathSnapshot;
import com.dragsim.macro.client.combat.ZealotPathfinder.Point;
import com.dragsim.macro.client.combat.ZealotPathfinder.WarpPreview;
import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.gui.GuiTheme;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.Vec3;

/**
 * In-world 3D pathfinding visualizer for the Zealot Bot.
 *
 * Renders the smoothed 3D A* path as a layered glowing ribbon with an animated forward pulse,
 * turn/jump waypoint halos, a pulsing goal beacon ring, and a smooth parabolic 3D warp arc +
 * landing halo whenever an AOTE/AOTV corridor warp is planned or executing.
 *
 * Hidden automatically in Recording Mode via {@code StealthMode.on()} in {@code DragsimMacroClient}.
 */
public final class ZealotPathOverlay {
	private static final double RIBBON_Y_OFFSET = 0.14;
	private static final double RING_Y_OFFSET = 0.08;
	private static final int WARP_ARC_SEGMENTS = 14;
	private static final double WARP_ARC_LIFT = 0.65;
	private static final long PULSE_PERIOD_MS = 1_400L;
	/** Energy packet travel speed along the path ribbon (blocks/sec). */
	private static final double FLOW_SPEED_BPS = 14.0;
	private static final double FLOW_PACKET_LEN = 2.4;

	private final ZealotController zealotBot;

	public ZealotPathOverlay(ZealotController zealotBot) {
		this.zealotBot = zealotBot;
	}

	public void renderWorld(LevelRenderContext ctx) {
		if (!zealotBot.isActive() || !zealotBot.getSettings().isShowPathVisualizer()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || mc.options.hideGui) {
			return;
		}
		PathSnapshot path = zealotBot.getPathSnapshot();
		if (path == null || !path.isValid()) {
			return;
		}
		Vec3 cam = ctx.levelState().cameraRenderState.pos;
		if (cam == null) {
			return;
		}

		float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		Vec3 playerPos = mc.player.getPosition(partial);
		long now = MacroClock.nowMs();
		double pulse = 0.5 + 0.5 * Math.sin(2.0 * Math.PI * (now % PULSE_PERIOD_MS) / (double) PULSE_PERIOD_MS);
		float base = mc.getWindow().getAppropriateLineWidth();

		PoseStack.Pose pose = ctx.poseStack().last();
		MultiBufferSource.BufferSource buffers = ctx.bufferSource();

		List<Point> pts = path.points();
		int startIdx = Math.max(0, Math.min(pts.size() - 1, path.activeIndex()));

		// 1. Subtle see-through pass so paths wrapping behind pillars/altar stay readable
		VertexConsumer xRay = buffers.getBuffer(WorldRender.LINES_SEE_THROUGH);
		drawRibbon(xRay, pose, cam, playerPos, pts, startIdx,
				WorldRender.argb(GuiTheme.ACCENT, 0x42), base * 1.3F);
		WarpPreview warp = path.warpPreview();
		if (warp != null) {
			drawWarpArc(xRay, pose, cam, playerPos, warp, pulse, base, true);
		}
		buffers.endBatch(WorldRender.LINES_SEE_THROUGH);

		// 2. Crisp depth-tested main pass: soft outer glow + bright inner core + energy flow + markers
		RenderType linesType = RenderTypes.linesTranslucent();
		VertexConsumer lines = buffers.getBuffer(linesType);

		// Layered path ribbon (soft wide glow + crisp bright core)
		drawRibbon(lines, pose, cam, playerPos, pts, startIdx,
				WorldRender.argb(GuiTheme.ACCENT, 0x48 + 0x18 * pulse), base * 4.4F);
		drawRibbon(lines, pose, cam, playerPos, pts, startIdx,
				WorldRender.argb(GuiTheme.ACCENT_BRIGHT, 0xD8 + 0x20 * pulse), base * 1.6F);

		// Flowing energy packet showing direction of travel
		drawFlowPacket(lines, pose, cam, playerPos, pts, startIdx, now, base);

		// Waypoint turn & jump markers
		for (int i = startIdx; i < pts.size(); i++) {
			Point p = pts.get(i);
			double rx = p.x() - cam.x;
			double ry = p.y() + RING_Y_OFFSET - cam.y;
			double rz = p.z() - cam.z;
			boolean isGoal = (i == pts.size() - 1);
			if (isGoal) {
				// Pulsing double goal halo
				WorldRender.drawRing(lines, pose, rx, ry, rz, 0.50, 18,
						WorldRender.argb(GuiTheme.ACCENT_BRIGHT, 0xD8), base * 1.8F);
				WorldRender.drawRing(lines, pose, rx, ry, rz, 0.65 + 0.14 * pulse, 18,
						WorldRender.argb(GuiTheme.ACCENT, 0x55 + 0x35 * (1.0 - pulse)), base * 2.8F);
			} else if (p.jumpNode()) {
				// Amber step-up / jump indicator
				int jumpCol = WorldRender.argb(GuiTheme.WARNING, 0xE8);
				WorldRender.drawRing(lines, pose, rx, ry, rz, 0.30, 8, jumpCol, base * 1.8F);
				WorldRender.segment(lines, pose, rx, ry, rz, rx, ry + 0.65, rz, jumpCol, base * 1.6F);
			} else {
				// Clean small diamond vertex marker
				WorldRender.drawRing(lines, pose, rx, ry, rz, 0.22, 4,
						WorldRender.argb(GuiTheme.ACCENT_BRIGHT, 0xB8), base * 1.4F);
			}
		}

		// Crisp foreground warp trajectory arc & landing ring
		if (warp != null) {
			drawWarpArc(lines, pose, cam, playerPos, warp, pulse, base, false);
		}
		buffers.endBatch(linesType);
	}

	private static void drawRibbon(VertexConsumer lines, PoseStack.Pose pose, Vec3 cam,
			Vec3 playerPos, List<Point> pts, int startIdx, int color, float width) {
		double px = playerPos.x - cam.x;
		double py = playerPos.y + RIBBON_Y_OFFSET - cam.y;
		double pz = playerPos.z - cam.z;
		for (int i = startIdx; i < pts.size(); i++) {
			Point p = pts.get(i);
			double nx = p.x() - cam.x;
			double ny = p.y() + RIBBON_Y_OFFSET - cam.y;
			double nz = p.z() - cam.z;
			WorldRender.segment(lines, pose, px, py, pz, nx, ny, nz, color, width);
			px = nx;
			py = ny;
			pz = nz;
		}
	}

	/** Draws a bright animated light pulse gliding along the path from player toward the goal. */
	private static void drawFlowPacket(VertexConsumer lines, PoseStack.Pose pose, Vec3 cam,
			Vec3 playerPos, List<Point> pts, int startIdx, long nowMs, float base) {
		// Compute total remaining ribbon length
		double totalLen = 0.0;
		double ax = playerPos.x, ay = playerPos.y + RIBBON_Y_OFFSET, az = playerPos.z;
		for (int i = startIdx; i < pts.size(); i++) {
			Point p = pts.get(i);
			totalLen += Math.hypot(Math.hypot(p.x() - ax, p.z() - az), (p.y() + RIBBON_Y_OFFSET) - ay);
			ax = p.x();
			ay = p.y() + RIBBON_Y_OFFSET;
			az = p.z();
		}
		if (totalLen < 1.5) return;

		double head = ((nowMs * 0.001) * FLOW_SPEED_BPS) % (totalLen + FLOW_PACKET_LEN);
		double tail = head - FLOW_PACKET_LEN;
		int glowCol = WorldRender.argb(0xFFF5EDFF, 0xEC);

		double walked = 0.0;
		ax = playerPos.x;
		ay = playerPos.y + RIBBON_Y_OFFSET;
		az = playerPos.z;
		for (int i = startIdx; i < pts.size(); i++) {
			Point p = pts.get(i);
			double bx = p.x(), by = p.y() + RIBBON_Y_OFFSET, bz = p.z();
			double segLen = Math.hypot(Math.hypot(bx - ax, bz - az), by - ay);
			if (segLen > 1e-4) {
				double segEnd = walked + segLen;
				double lo = Math.max(walked, tail);
				double hi = Math.min(segEnd, head);
				if (hi > lo) {
					double t0 = (lo - walked) / segLen;
					double t1 = (hi - walked) / segLen;
					WorldRender.segment(lines, pose,
							ax + (bx - ax) * t0 - cam.x, ay + (by - ay) * t0 - cam.y, az + (bz - az) * t0 - cam.z,
							ax + (bx - ax) * t1 - cam.x, ay + (by - ay) * t1 - cam.y, az + (bz - az) * t1 - cam.z,
							glowCol, base * 2.8F);
				}
				walked = segEnd;
			}
			ax = bx;
			ay = by;
			az = bz;
		}
	}

	/** Draws a sleek parabolic 3D warp trajectory arc and landing halo ring for AOTE/AOTV warps. */
	private static void drawWarpArc(VertexConsumer lines, PoseStack.Pose pose, Vec3 cam,
			Vec3 playerPos, WarpPreview warp, double pulse, float base, boolean seeThrough) {
		int arcRgb = 0xFF38BDF8; // crisp sky-cyan contrasting distinctly against path accent
		int coreCol = WorldRender.argb(arcRgb, seeThrough ? 0x58 : (0xCC + 0x28 * pulse));
		int glowCol = WorldRender.argb(arcRgb, seeThrough ? 0x28 : 0x48);

		double x0 = playerPos.x - cam.x;
		double y0 = playerPos.y + 0.9 - cam.y;
		double z0 = playerPos.z - cam.z;
		double x1 = warp.toX() - cam.x;
		double y1 = warp.toY() + RING_Y_OFFSET - cam.y;
		double z1 = warp.toZ() - cam.z;

		double px = x0, py = y0, pz = z0;
		for (int s = 1; s <= WARP_ARC_SEGMENTS; s++) {
			double t = s / (double) WARP_ARC_SEGMENTS;
			double lift = 4.0 * t * (1.0 - t) * WARP_ARC_LIFT;
			double nx = x0 + (x1 - x0) * t;
			double ny = y0 + (y1 - y0) * t + lift;
			double nz = z0 + (z1 - z0) * t;
			if (!seeThrough) {
				WorldRender.segment(lines, pose, px, py, pz, nx, ny, nz, glowCol, base * 4.2F);
			}
			WorldRender.segment(lines, pose, px, py, pz, nx, ny, nz, coreCol, base * 1.7F);
			px = nx;
			py = ny;
			pz = nz;
		}

		// Landing halo ring at predicted AOTE destination
		WorldRender.drawRing(lines, pose, x1, y1, z1, 0.42, 16, coreCol, base * 1.8F);
		if (!seeThrough) {
			WorldRender.drawRing(lines, pose, x1, y1, z1, 0.56 + 0.12 * pulse, 16, glowCol, base * 2.6F);
		}
	}
}
