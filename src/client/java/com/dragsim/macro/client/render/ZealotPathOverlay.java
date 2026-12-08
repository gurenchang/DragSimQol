package com.dragsim.macro.client.render;

import com.dragsim.macro.client.combat.ZealotController;
import com.dragsim.macro.client.combat.ZealotPathfinder.PathSnapshot;
import com.dragsim.macro.client.combat.ZealotPathfinder.Point;
import com.dragsim.macro.client.combat.ZealotPathfinder.WarpPreview;
import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.core.RotationMath;
import com.dragsim.macro.client.gui.GuiTheme;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.Vec3;

/**
 * Sleek holographic 3D pathfinding visualizer for the Zealot Bot.
 *
 * Smooths raw A* waypoints through a Catmull-Rom 3D spline and renders:
 *   - A tapered translucent floor ribbon (double-sided depth-tested quads) that fades smoothly near feet,
 *   - Soft twin neon edge rails + glowing center spine + animated directional chevron pulses,
 *   - Subtle wall-peek x-ray trace behind terrain,
 *   - Radial-gradient pulsing goal floor pad + concentric halo rings,
 *   - Minimalist amber jump-arch hints on 1-block step-ups,
 *   - Luminous cyan parabolic warp trajectory arc + travelling spark + landing pad disc.
 *
 * Hidden automatically in Recording Mode via {@code StealthMode.on()}.
 */
public final class ZealotPathOverlay {
	private static final double RIBBON_Y = 0.07;
	private static final double RIBBON_HALF_W = 0.15;
	private static final double RIBBON_OUTER_W = 0.34;
	private static final double FOOT_FADE_START = 0.35;
	private static final double FOOT_FADE_END = 1.75;
	private static final int SPLINE_SUBDIVISIONS = 6;
	private static final int WARP_ARC_SEGMENTS = 20;
	private static final double WARP_ARC_LIFT = 0.72;
	private static final long PULSE_PERIOD_MS = 1_500L;
	/** Forward flow speed of animated chevrons & light pulses along the spline (blocks/sec). */
	private static final double FLOW_SPEED_BPS = 7.5;
	private static final double CHEVRON_SPACING = 3.8;
	private static final int WARP_CYAN_RGB = 0xFF38BDF8;

	private final ZealotController zealotBot;
	private final List<double[]> controlBuf = new ArrayList<>(32);
	private final List<double[]> curveBuf = new ArrayList<>(160);

	public ZealotPathOverlay(ZealotController zealotBot) {
		this.zealotBot = zealotBot;
	}

	/** Pure Catmull-Rom 3D spline sampler (appends camera-independent world points into {@code out}). */
	static void sampleSmoothCurve(List<double[]> controls, List<double[]> out) {
		out.clear();
		int n = controls.size();
		if (n == 0) return;
		if (n == 1) {
			out.add(controls.get(0));
			return;
		}
		if (n == 2) {
			double[] a = controls.get(0);
			double[] b = controls.get(1);
			double dist = Math.hypot(b[0] - a[0], b[2] - a[2]);
			int steps = Math.max(2, Math.min(14, (int) Math.ceil(dist * 1.2)));
			for (int s = 0; s <= steps; s++) {
				double t = s / (double) steps;
				out.add(new double[] {
						a[0] + (b[0] - a[0]) * t,
						a[1] + (b[1] - a[1]) * t,
						a[2] + (b[2] - a[2]) * t
				});
			}
			return;
		}

		out.add(controls.get(0));
		for (int i = 0; i < n - 1; i++) {
			double[] p0 = controls.get(Math.max(0, i - 1));
			double[] p1 = controls.get(i);
			double[] p2 = controls.get(i + 1);
			double[] p3 = controls.get(Math.min(n - 1, i + 2));

			double segLen = Math.hypot(p2[0] - p1[0], p2[2] - p1[2]);
			int subs = Math.max(2, Math.min(10, (int) Math.ceil(segLen * 1.1)));
			if (subs < SPLINE_SUBDIVISIONS && segLen > 1.2) subs = SPLINE_SUBDIVISIONS;

			double minY = Math.min(p1[1], p2[1]);
			double maxY = Math.max(p1[1], p2[1]);
			for (int s = 1; s <= subs; s++) {
				double t = s / (double) subs;
				double x = catmullRom(p0[0], p1[0], p2[0], p3[0], t);
				double z = catmullRom(p0[2], p1[2], p2[2], p3[2], t);
				// Keep Y smoothly interpolated between segment endpoints (prevents dipping into floor blocks)
				double y = RotationMath.clamp(p1[1] + (p2[1] - p1[1]) * RotationMath.smoothstep01(t), minY, maxY);
				out.add(new double[] { x, y, z });
			}
		}
	}

	private static double catmullRom(double p0, double p1, double p2, double p3, double t) {
		double t2 = t * t;
		double t3 = t2 * t;
		return 0.5 * ((2.0 * p1)
				+ (-p0 + p2) * t
				+ (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2
				+ (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3);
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

		List<Point> pts = path.points();
		int startIdx = Math.max(0, Math.min(pts.size() - 1, path.activeIndex()));

		// Build smoothed 3D spline from interpolated player feet through active waypoints
		controlBuf.clear();
		controlBuf.add(new double[] { playerPos.x, playerPos.y + RIBBON_Y, playerPos.z });
		for (int i = startIdx; i < pts.size(); i++) {
			Point p = pts.get(i);
			double[] prev = controlBuf.get(controlBuf.size() - 1);
			if (Math.hypot(p.x() - prev[0], p.z() - prev[2]) > 0.25) {
				controlBuf.add(new double[] { p.x(), p.y() + RIBBON_Y, p.z() });
			}
		}
		if (controlBuf.size() < 2) return;
		sampleSmoothCurve(controlBuf, curveBuf);

		PoseStack.Pose pose = ctx.poseStack().last();
		MultiBufferSource.BufferSource buffers = ctx.bufferSource();
		WarpPreview warp = path.warpPreview();
		Point goalPt = pts.get(pts.size() - 1);

		// ================================================================ Pass 1: Translucent 3D Floor Ribbon & Pads
		VertexConsumer quads = buffers.getBuffer(WorldRender.QUADS_DEPTH);
		drawRibbonQuads(quads, pose, cam, curveBuf, pulse);

		// Radial-gradient glowing goal floor disc
		double gx = goalPt.x() - cam.x;
		double gy = goalPt.y() + RIBBON_Y - cam.y;
		double gz = goalPt.z() - cam.z;
		WorldRender.drawFilledDisc(quads, pose, gx, gy, gz, 0.72 + 0.08 * pulse, 24,
				WorldRender.argb(GuiTheme.ACCENT_BRIGHT, 0x52 + 0x1E * pulse),
				WorldRender.argb(GuiTheme.ACCENT, 0x00));

		// Soft cyan landing pad disc + subtle vertical veil under warp arc
		if (warp != null) {
			double lx = warp.toX() - cam.x;
			double ly = warp.toY() + RIBBON_Y - cam.y;
			double lz = warp.toZ() - cam.z;
			WorldRender.drawFilledDisc(quads, pose, lx, ly, lz, 0.62 + 0.08 * pulse, 22,
					WorldRender.argb(WARP_CYAN_RGB, 0x5C + 0x1E * pulse),
					WorldRender.argb(WARP_CYAN_RGB, 0x00));
			drawWarpArcVeil(quads, pose, cam, playerPos, warp, pulse);
		}
		buffers.endBatch(WorldRender.QUADS_DEPTH);

		// ================================================================ Pass 2: Subtle Wall-Peek X-Ray Trace
		VertexConsumer xRay = buffers.getBuffer(WorldRender.LINES_SEE_THROUGH);
		drawSplineLine(xRay, pose, cam, curveBuf, GuiTheme.ACCENT, 0x2E, base * 1.1F, true);
		if (warp != null) {
			drawWarpArcLines(xRay, pose, cam, playerPos, warp, now, pulse, base, true);
		}
		buffers.endBatch(WorldRender.LINES_SEE_THROUGH);

		// ================================================================ Pass 3: Crisp Foreground Neon Rails, Flow & Halos
		RenderType linesType = RenderTypes.linesTranslucent();
		VertexConsumer lines = buffers.getBuffer(linesType);

		// Twin subtle side rails + glowing center spine
		drawRibbonRails(lines, pose, cam, curveBuf, pulse, base);
		drawSplineLine(lines, pose, cam, curveBuf, GuiTheme.ACCENT_BRIGHT, 0xCC + 0x22 * pulse, base * 1.35F, true);

		// Smoothly gliding directional chevrons along the spline
		drawFlowChevrons(lines, pose, cam, curveBuf, now, base);

		// Minimalist step-up jump arches (no blocky sticks or diamond clutter)
		for (int i = startIdx; i < pts.size() - 1; i++) {
			Point p = pts.get(i);
			if (!p.jumpNode()) continue;
			drawJumpHint(lines, pose, cam, p, pulse, base);
		}

		// Clean 24-segment pulsing concentric goal rings
		WorldRender.drawRing(lines, pose, gx, gy + 0.01, gz, 0.44, 24,
				WorldRender.argb(0xFFF5EDFF, 0xDC), base * 1.5F);
		WorldRender.drawRing(lines, pose, gx, gy + 0.01, gz, 0.64 + 0.14 * pulse, 24,
				WorldRender.argb(GuiTheme.ACCENT_BRIGHT, 0x6A + 0x3A * (1.0 - pulse)), base * 2.2F);

		// Luminous cyan parabolic warp arc + animated travelling spark + landing rings
		if (warp != null) {
			drawWarpArcLines(lines, pose, cam, playerPos, warp, now, pulse, base, false);
		}
		buffers.endBatch(linesType);
	}

	/** Draws a soft dual-band translucent floor ribbon (bright core tape + feathered transparent outer skirts). */
	private static void drawRibbonQuads(VertexConsumer quads, PoseStack.Pose pose, Vec3 cam,
			List<double[]> curve, double pulse) {
		int n = curve.size();
		if (n < 2) return;
		double walked = 0.0;
		double coreAlpha = (0x38 + 0x12 * pulse);
		double innerAlpha = (0x1E + 0x0A * pulse);

		double prevX = curve.get(0)[0], prevY = curve.get(0)[1], prevZ = curve.get(0)[2];
		double[] prevRight = tangentRight(curve, 0);
		double prevFade = 0.0;

		for (int i = 1; i < n; i++) {
			double[] cur = curve.get(i);
			walked += Math.hypot(cur[0] - prevX, cur[2] - prevZ);
			double fade = footFade(walked);
			double[] curRight = tangentRight(curve, i);

			if (fade > 0.01 || prevFade > 0.01) {
				int cCore0 = WorldRender.argb(GuiTheme.ACCENT_BRIGHT, coreAlpha * prevFade);
				int cCore1 = WorldRender.argb(GuiTheme.ACCENT_BRIGHT, coreAlpha * fade);
				int cEdge0 = WorldRender.argb(GuiTheme.ACCENT, innerAlpha * prevFade);
				int cEdge1 = WorldRender.argb(GuiTheme.ACCENT, innerAlpha * fade);
				int cZero = WorldRender.argb(GuiTheme.ACCENT, 0.0);

				double ax = prevX - cam.x, ay = prevY - cam.y, az = prevZ - cam.z;
				double bx = cur[0] - cam.x, by = cur[1] - cam.y, bz = cur[2] - cam.z;

				// Center glowing strip (left-inner to right-inner)
				quadStrip(quads, pose,
						ax - prevRight[0] * RIBBON_HALF_W, ay, az - prevRight[1] * RIBBON_HALF_W, cEdge0,
						ax, ay + 0.004, az, cCore0,
						bx, by + 0.004, bz, cCore1,
						bx - curRight[0] * RIBBON_HALF_W, by, bz - curRight[1] * RIBBON_HALF_W, cEdge1);
				quadStrip(quads, pose,
						ax, ay + 0.004, az, cCore0,
						ax + prevRight[0] * RIBBON_HALF_W, ay, az + prevRight[1] * RIBBON_HALF_W, cEdge0,
						bx + curRight[0] * RIBBON_HALF_W, by, bz + curRight[1] * RIBBON_HALF_W, cEdge1,
						bx, by + 0.004, bz, cCore1);

				// Feathered outer glow skirts fading smoothly to 0 alpha
				quadStrip(quads, pose,
						ax - prevRight[0] * RIBBON_OUTER_W, ay - 0.003, az - prevRight[1] * RIBBON_OUTER_W, cZero,
						ax - prevRight[0] * RIBBON_HALF_W, ay, az - prevRight[1] * RIBBON_HALF_W, cEdge0,
						bx - curRight[0] * RIBBON_HALF_W, by, bz - curRight[1] * RIBBON_HALF_W, cEdge1,
						bx - curRight[0] * RIBBON_OUTER_W, by - 0.003, bz - curRight[1] * RIBBON_OUTER_W, cZero);
				quadStrip(quads, pose,
						ax + prevRight[0] * RIBBON_HALF_W, ay, az + prevRight[1] * RIBBON_HALF_W, cEdge0,
						ax + prevRight[0] * RIBBON_OUTER_W, ay - 0.003, az + prevRight[1] * RIBBON_OUTER_W, cZero,
						bx + curRight[0] * RIBBON_OUTER_W, by - 0.003, bz + curRight[1] * RIBBON_OUTER_W, cZero,
						bx + curRight[0] * RIBBON_HALF_W, by, bz + curRight[1] * RIBBON_HALF_W, cEdge1);
			}

			prevX = cur[0];
			prevY = cur[1];
			prevZ = cur[2];
			prevRight = curRight;
			prevFade = fade;
		}
	}

	private static void drawRibbonRails(VertexConsumer lines, PoseStack.Pose pose, Vec3 cam,
			List<double[]> curve, double pulse, float base) {
		int n = curve.size();
		if (n < 2) return;
		double walked = 0.0;
		double maxAlpha = 0x76 + 0x1E * pulse;
		double[] prev = curve.get(0);
		double[] prevR = tangentRight(curve, 0);
		for (int i = 1; i < n; i++) {
			double[] cur = curve.get(i);
			walked += Math.hypot(cur[0] - prev[0], cur[2] - prev[2]);
			double fade = footFade(walked);
			double[] curR = tangentRight(curve, i);
			if (fade > 0.05) {
				int col = WorldRender.argb(GuiTheme.ACCENT, maxAlpha * fade);
				for (double side : new double[] { -RIBBON_HALF_W, RIBBON_HALF_W }) {
					WorldRender.segment(lines, pose,
							prev[0] + prevR[0] * side - cam.x, prev[1] + 0.005 - cam.y, prev[2] + prevR[1] * side - cam.z,
							cur[0] + curR[0] * side - cam.x, cur[1] + 0.005 - cam.y, cur[2] + curR[1] * side - cam.z,
							col, base * 1.15F);
				}
			}
			prev = cur;
			prevR = curR;
		}
	}

	private static void drawSplineLine(VertexConsumer lines, PoseStack.Pose pose, Vec3 cam,
			List<double[]> curve, int rgb, double maxAlpha, float width, boolean applyFootFade) {
		double walked = 0.0;
		double[] prev = curve.get(0);
		for (int i = 1; i < curve.size(); i++) {
			double[] cur = curve.get(i);
			walked += Math.hypot(cur[0] - prev[0], cur[2] - prev[2]);
			double fade = applyFootFade ? footFade(walked) : 1.0;
			if (fade > 0.02) {
				WorldRender.segment(lines, pose,
						prev[0] - cam.x, prev[1] + 0.01 - cam.y, prev[2] - cam.z,
						cur[0] - cam.x, cur[1] + 0.01 - cam.y, cur[2] - cam.z,
						WorldRender.argb(rgb, maxAlpha * fade), width);
			}
			prev = cur;
		}
	}

	/** Draws crisp sleek forward chevron arrows gliding continuously along the curved path. */
	private static void drawFlowChevrons(VertexConsumer lines, PoseStack.Pose pose, Vec3 cam,
			List<double[]> curve, long nowMs, float base) {
		double phase = ((nowMs * 0.001) * FLOW_SPEED_BPS) % CHEVRON_SPACING;
		double nextAt = Math.max(FOOT_FADE_END, phase);
		double walked = 0.0;
		double[] prev = curve.get(0);
		int col = WorldRender.argb(0xFFF5EDFF, 0xE6);

		for (int i = 1; i < curve.size(); i++) {
			double[] cur = curve.get(i);
			double dx = cur[0] - prev[0];
			double dy = cur[1] - prev[1];
			double dz = cur[2] - prev[2];
			double segLen = Math.hypot(dx, dz);
			if (segLen > 1e-4) {
				double segEnd = walked + segLen;
				double fx = dx / segLen;
				double fz = dz / segLen;
				double rx = -fz;
				double rz = fx;
				while (nextAt <= segEnd) {
					double t = (nextAt - walked) / segLen;
					double tipX = prev[0] + dx * t - cam.x;
					double tipY = prev[1] + dy * t + 0.02 - cam.y;
					double tipZ = prev[2] + dz * t - cam.z;
					double wingBack = 0.24;
					double wingHalf = 0.20;
					WorldRender.segment(lines, pose,
							tipX - fx * wingBack - rx * wingHalf, tipY, tipZ - fz * wingBack - rz * wingHalf,
							tipX, tipY, tipZ, col, base * 1.7F);
					WorldRender.segment(lines, pose,
							tipX - fx * wingBack + rx * wingHalf, tipY, tipZ - fz * wingBack + rz * wingHalf,
							tipX, tipY, tipZ, col, base * 1.7F);
					nextAt += CHEVRON_SPACING;
				}
				walked = segEnd;
			}
			prev = cur;
		}
	}

	/** Minimalist amber glowing upward ring/arch marking a 1-block step-up. */
	private static void drawJumpHint(VertexConsumer lines, PoseStack.Pose pose, Vec3 cam,
			Point p, double pulse, float base) {
		double x = p.x() - cam.x;
		double y = p.y() + 0.08 - cam.y;
		double z = p.z() - cam.z;
		WorldRender.drawRing(lines, pose, x, y, z, 0.26, 14,
				WorldRender.argb(GuiTheme.WARNING, 0xCC + 0x24 * pulse), base * 1.5F);
		WorldRender.drawRing(lines, pose, x, y + 0.16 + 0.08 * pulse, z, 0.16, 12,
				WorldRender.argb(0xFFFFF4D2, 0xB8), base * 1.2F);
	}

	/** Translucent holographic curtain veil beneath the parabolic warp arc. */
	private static void drawWarpArcVeil(VertexConsumer quads, PoseStack.Pose pose, Vec3 cam,
			Vec3 playerPos, WarpPreview warp, double pulse) {
		double x0 = playerPos.x - cam.x, y0 = playerPos.y + 0.2 - cam.y, z0 = playerPos.z - cam.z;
		double x1 = warp.toX() - cam.x, y1 = warp.toY() + RIBBON_Y - cam.y, z1 = warp.toZ() - cam.z;
		if (Math.hypot(x1 - x0, z1 - z0) < 0.9) return;
		int topCol = WorldRender.argb(WARP_CYAN_RGB, 0x24 + 0x10 * pulse);
		int botCol = WorldRender.argb(WARP_CYAN_RGB, 0x00);

		double px = x0, pyTop = y0 + 0.55, pyBot = y0, pz = z0;
		for (int s = 1; s <= WARP_ARC_SEGMENTS; s++) {
			double t = s / (double) WARP_ARC_SEGMENTS;
			double lift = 4.0 * t * (1.0 - t) * WARP_ARC_LIFT;
			double nx = x0 + (x1 - x0) * t;
			double nyBot = y0 + (y1 - y0) * t;
			double nyTop = nyBot + 0.55 * (1.0 - t) + lift;
			double nz = z0 + (z1 - z0) * t;
			quadStrip(quads, pose,
					px, pyBot, pz, botCol,
					px, pyTop, pz, topCol,
					nx, nyTop, nz, topCol,
					nx, nyBot, nz, botCol);
			px = nx;
			pyTop = nyTop;
			pyBot = nyBot;
			pz = nz;
		}
	}

	/** Smooth 20-segment parabolic warp arc with animated white-cyan travelling spark and landing rings. */
	private static void drawWarpArcLines(VertexConsumer lines, PoseStack.Pose pose, Vec3 cam,
			Vec3 playerPos, WarpPreview warp, long nowMs, double pulse, float base, boolean seeThrough) {
		double x0 = playerPos.x - cam.x, y0 = playerPos.y + 0.75 - cam.y, z0 = playerPos.z - cam.z;
		double x1 = warp.toX() - cam.x, y1 = warp.toY() + RIBBON_Y - cam.y, z1 = warp.toZ() - cam.z;
		int coreCol = WorldRender.argb(WARP_CYAN_RGB, seeThrough ? 0x44 : (0xCC + 0x24 * pulse));
		int glowCol = WorldRender.argb(WARP_CYAN_RGB, 0x3C);
		int sparkCol = WorldRender.argb(0xFFE0F7FF, 0xFA);

		double sparkT = ((nowMs % 900L) / 900.0);
		double px = x0, py = y0, pz = z0;
		for (int s = 1; s <= WARP_ARC_SEGMENTS; s++) {
			double t = s / (double) WARP_ARC_SEGMENTS;
			double lift = 4.0 * t * (1.0 - t) * WARP_ARC_LIFT;
			double nx = x0 + (x1 - x0) * t;
			double ny = y0 + (y1 - y0) * t + lift;
			double nz = z0 + (z1 - z0) * t;
			if (!seeThrough) {
				WorldRender.segment(lines, pose, px, py, pz, nx, ny, nz, glowCol, base * 4.0F);
				boolean nearSpark = Math.abs(t - sparkT) < 0.09;
				WorldRender.segment(lines, pose, px, py, pz, nx, ny, nz,
						nearSpark ? sparkCol : coreCol, nearSpark ? base * 2.5F : base * 1.5F);
			} else {
				WorldRender.segment(lines, pose, px, py, pz, nx, ny, nz, coreCol, base * 1.2F);
			}
			px = nx;
			py = ny;
			pz = nz;
		}

		// Concentric landing halo rings
		WorldRender.drawRing(lines, pose, x1, y1 + 0.01, z1, 0.38, 22,
				seeThrough ? coreCol : WorldRender.argb(0xFFE0F7FF, 0xDC), base * 1.6F);
		if (!seeThrough) {
			WorldRender.drawRing(lines, pose, x1, y1 + 0.01, z1, 0.56 + 0.12 * pulse, 22,
					WorldRender.argb(WARP_CYAN_RGB, 0x62 + 0x36 * (1.0 - pulse)), base * 2.2F);
		}
	}

	private static double footFade(double distFromFeet) {
		return RotationMath.smoothstep01((distFromFeet - FOOT_FADE_START) / (FOOT_FADE_END - FOOT_FADE_START));
	}

	private static double[] tangentRight(List<double[]> curve, int idx) {
		int a = Math.max(0, idx - 1);
		int b = Math.min(curve.size() - 1, idx + 1);
		double dx = curve.get(b)[0] - curve.get(a)[0];
		double dz = curve.get(b)[2] - curve.get(a)[2];
		double len = Math.hypot(dx, dz);
		if (len < 1e-6) return new double[] { 1.0, 0.0 };
		return new double[] { -dz / len, dx / len };
	}

	private static void quadStrip(VertexConsumer quads, PoseStack.Pose pose,
			double x1, double y1, double z1, int c1,
			double x2, double y2, double z2, int c2,
			double x3, double y3, double z3, int c3,
			double x4, double y4, double z4, int c4) {
		quads.addVertex(pose, (float) x1, (float) y1, (float) z1).setColor(c1);
		quads.addVertex(pose, (float) x2, (float) y2, (float) z2).setColor(c2);
		quads.addVertex(pose, (float) x3, (float) y3, (float) z3).setColor(c3);
		quads.addVertex(pose, (float) x4, (float) y4, (float) z4).setColor(c4);
	}
}
