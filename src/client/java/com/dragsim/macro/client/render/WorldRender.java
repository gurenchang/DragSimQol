package com.dragsim.macro.client.render;

import com.dragsim.macro.DragsimMacroMod;
import com.dragsim.macro.client.gui.GuiPaint;
import com.dragsim.macro.client.gui.GuiTheme;
import com.dragsim.macro.client.gui.UiFont;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Locale;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.LayeringTransform;
import net.minecraft.client.renderer.rendertype.OutputTarget;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * Shared 3D world geometry helpers, see-through {@link RenderType}s, and projected 2-line waypoint labels.
 * Eliminates cross-overlay coupling between {@link TargetBlockHighlight}, {@link DragonSpawnOverlay},
 * and {@link MiningSpotWaypointOverlay}.
 */
public final class WorldRender {
	/** The 12 edges of an 8-corner AABB indexed by bitmask {@code (xBit | yBit<<1 | zBit<<2)}. */
	public static final int[][] BOX_EDGES = {
			{0, 1}, {1, 3}, {3, 2}, {2, 0},
			{4, 5}, {5, 7}, {7, 6}, {6, 4},
			{0, 4}, {1, 5}, {2, 6}, {3, 7}
	};

	/** The 4 edges of the top (y max) face of an 8-corner AABB. */
	public static final int[][] TOP_EDGES = {{2, 3}, {3, 7}, {7, 6}, {6, 2}};

	/** Translucent lines that ignore depth (for markers that must show through blocks). */
	public static final RenderType LINES_SEE_THROUGH = RenderType.create("dragsimmacro_lines_see_through",
			RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
							.withLocation(DragsimMacroMod.id("pipeline/lines_see_through"))
							.withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false))
							.build()))
					.setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
					.setOutputTarget(OutputTarget.ITEM_ENTITY_TARGET)
					.createRenderSetup());

	/** Translucent filled quads that ignore depth (for markers that must show through blocks). */
	public static final RenderType QUADS_SEE_THROUGH = RenderType.create("dragsimmacro_quads_see_through",
			RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
							.withLocation(DragsimMacroMod.id("pipeline/quads_see_through"))
							.withCull(false)
							.withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false))
							.build()))
					.sortOnUpload()
					.createRenderSetup());

	/** Double-sided, depth-tested translucent filled quads (for sleek 3D ribbons and floor halos). */
	public static final RenderType QUADS_DEPTH = RenderType.create("dragsimmacro_quads_depth",
			RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
							.withLocation(DragsimMacroMod.id("pipeline/quads_depth"))
							.withCull(false)
							.build()))
					.sortOnUpload()
					.createRenderSetup());

	private WorldRender() {
	}

	/** Camera-relative 8 corners of box {@code b = [minX,minY,minZ,maxX,maxY,maxZ]} grown by {@code grow}. */
	public static void setBoxCorners(double[][] out, double[] b, double grow, Vec3 cam) {
		for (int i = 0; i < 8; i++) {
			out[i][0] = ((i & 1) == 0 ? b[0] - grow : b[3] + grow) - cam.x;
			out[i][1] = ((i & 2) == 0 ? b[1] - grow : b[4] + grow) - cam.y;
			out[i][2] = ((i & 4) == 0 ? b[2] - grow : b[5] + grow) - cam.z;
		}
	}

	/** Draws all 6 faces of an 8-corner box (zero heap allocation). */
	public static void drawBoxFaces(VertexConsumer c, PoseStack.Pose pose, double[][] k, int color) {
		quad(c, pose, k, color, 0, 1, 3, 2); // z min
		quad(c, pose, k, color, 4, 6, 7, 5); // z max
		quad(c, pose, k, color, 0, 2, 6, 4); // x min
		quad(c, pose, k, color, 1, 5, 7, 3); // x max
		quad(c, pose, k, color, 0, 4, 5, 1); // y min
		quad(c, pose, k, color, 2, 3, 7, 6); // y max
	}

	private static void quad(VertexConsumer c, PoseStack.Pose pose, double[][] k, int color,
			int a, int b, int d, int e) {
		c.addVertex(pose, (float) k[a][0], (float) k[a][1], (float) k[a][2]).setColor(color);
		c.addVertex(pose, (float) k[b][0], (float) k[b][1], (float) k[b][2]).setColor(color);
		c.addVertex(pose, (float) k[d][0], (float) k[d][1], (float) k[d][2]).setColor(color);
		c.addVertex(pose, (float) k[e][0], (float) k[e][1], (float) k[e][2]).setColor(color);
	}

	/** Draws all 12 edges of an 8-corner box. */
	public static void drawBoxEdges(VertexConsumer c, PoseStack.Pose pose, double[][] k, int color, float width) {
		for (int[] e : BOX_EDGES) {
			segment(c, pose, k[e[0]], k[e[1]], 1.0, color, width);
		}
	}

	/** Draws sleek 3D L-brackets at all 8 corners of a box (fraction {@code frac} of each edge's length). */
	public static void drawCornerBrackets(VertexConsumer c, PoseStack.Pose pose, double[][] k,
			double frac, int color, float width) {
		double f = Math.max(0.05, Math.min(0.45, frac));
		for (int[] e : BOX_EDGES) {
			segment(c, pose, k[e[0]], k[e[1]], f, color, width);
			segment(c, pose, k[e[1]], k[e[0]], f, color, width);
		}
	}

	/** Draws a horizontal 3D circle ring centered at camera-relative {@code (cx, cy, cz)}. */
	public static void drawRing(VertexConsumer c, PoseStack.Pose pose,
			double cx, double cy, double cz, double radius, int segments, int color, float width) {
		int segs = Math.max(6, segments);
		double prevX = cx + radius;
		double prevZ = cz;
		for (int i = 1; i <= segs; i++) {
			double ang = (2.0 * Math.PI * i) / segs;
			double nx = cx + Math.cos(ang) * radius;
			double nz = cz + Math.sin(ang) * radius;
			segment(c, pose, prevX, cy, prevZ, nx, cy, nz, color, width);
			prevX = nx;
			prevZ = nz;
		}
	}

	/** Draws a radial-gradient horizontal filled disc (center color fading smoothly to rim color). */
	public static void drawFilledDisc(VertexConsumer quads, PoseStack.Pose pose,
			double cx, double cy, double cz, double radius, int segments, int centerColor, int rimColor) {
		int segs = Math.max(8, segments);
		float fcx = (float) cx, fcy = (float) cy, fcz = (float) cz;
		double prevX = cx + radius;
		double prevZ = cz;
		for (int i = 1; i <= segs; i++) {
			double ang = (2.0 * Math.PI * i) / segs;
			double nx = cx + Math.cos(ang) * radius;
			double nz = cz + Math.sin(ang) * radius;
			// Degenerate quad (center -> center -> prev -> next) renders a clean radial gradient wedge.
			quads.addVertex(pose, fcx, fcy, fcz).setColor(centerColor);
			quads.addVertex(pose, fcx, fcy, fcz).setColor(centerColor);
			quads.addVertex(pose, (float) prevX, fcy, (float) prevZ).setColor(rimColor);
			quads.addVertex(pose, (float) nx, fcy, (float) nz).setColor(rimColor);
			prevX = nx;
			prevZ = nz;
		}
	}

	/** Draws a line segment from {@code from} toward {@code to}, covering fraction {@code t} of the length. */
	public static void segment(VertexConsumer c, PoseStack.Pose pose, double[] from, double[] to, double t,
			int color, float width) {
		segment(c, pose,
				from[0], from[1], from[2],
				from[0] + (to[0] - from[0]) * t,
				from[1] + (to[1] - from[1]) * t,
				from[2] + (to[2] - from[2]) * t,
				color, width);
	}

	/** Draws a line segment between two camera-relative coordinates (zero array allocation). */
	public static void segment(VertexConsumer c, PoseStack.Pose pose,
			double x1, double y1, double z1, double x2, double y2, double z2,
			int color, float width) {
		float dx = (float) (x2 - x1), dy = (float) (y2 - y1), dz = (float) (z2 - z1);
		float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
		if (len <= 1.0E-6F) return;
		float nx = dx / len, ny = dy / len, nz = dz / len;
		c.addVertex(pose, (float) x1, (float) y1, (float) z1)
				.setColor(color).setNormal(pose, nx, ny, nz).setLineWidth(width);
		c.addVertex(pose, (float) x2, (float) y2, (float) z2)
				.setColor(color).setNormal(pose, nx, ny, nz).setLineWidth(width);
	}

	/** Replaces alpha channel of {@code rgb} using a 0..255 double alpha value. */
	public static int argb(int rgb, double alpha) {
		return GuiPaint.withAlpha(rgb, (int) Math.round(alpha));
	}

	/** Draws a centered two-line projected waypoint label (title + rounded distance in meters) above {@code (x, y)}. */
	public static void drawWaypointLabel(GuiGraphicsExtractor g, Font font, double screenX, double screenY,
			String title, int titleColor, double distanceMeters, int alpha255) {
		Component name = UiFont.text(title);
		Component dist = UiFont.small(String.format(Locale.ROOT, "%.0fm", distanceMeters));
		int lx = (int) Math.round(screenX);
		int ly = (int) Math.round(screenY);
		g.text(font, name, lx - font.width(name) / 2, ly - UiFont.BODY_H - UiFont.SMALL_H - 2,
				GuiPaint.withAlpha(titleColor, alpha255), true);
		g.text(font, dist, lx - font.width(dist) / 2, ly - UiFont.SMALL_H - 1,
				GuiPaint.withAlpha(GuiTheme.TEXT_SECONDARY, alpha255), true);
	}
}
