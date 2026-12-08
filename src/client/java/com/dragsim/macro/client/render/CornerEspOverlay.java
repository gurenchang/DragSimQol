/*
 * World-to-screen projection technique adapted from Epsilon
 * (https://github.com/XTGY/Epsilon, Apache-2.0). See NOTICE.md.
 */
package com.dragsim.macro.client.render;

import com.dragsim.macro.client.combat.ZealotController;
import com.dragsim.macro.client.combat.ZealotTarget.Candidate;
import com.dragsim.macro.client.combat.ZealotType;
import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.gui.GuiPaint;
import com.dragsim.macro.client.gui.GuiTheme;
import com.dragsim.macro.client.gui.UiFont;
import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * 2D corner-bracket ESP for Zealots scanned by {@link ZealotController}.
 * Draws only when enabled (hidden automatically in Recording Mode via {@code StealthMode.hide}).
 */
public final class CornerEspOverlay implements HudElement {
	private static int rgbNormal() { return GuiTheme.ESP_NORMAL; }
	private static int rgbTarget() { return GuiTheme.ESP_TARGET; }
	private static int rgbSpecial() { return GuiTheme.ESP_SPECIAL; }

	private static final int ALPHA_NORMAL_MAX = 155;
	private static final int ALPHA_TARGET_MAX = 250;
	private static final int ALPHA_SPECIAL_MAX = 210;
	private static final double TARGET_CORNER_LEN_SCALE = 1.35;
	private static final int MAX_DRAWN = 18;

	private final ZealotController zealotBot;
	private final Matrix4f viewProjection = new Matrix4f();
	private final Vector4f projOut = new Vector4f();
	private final double[] projScreen = new double[2];

	public CornerEspOverlay(ZealotController zealotBot) {
		this.zealotBot = zealotBot;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		if (MacroConfig.get().getEspMode() == EspMode.OFF || !zealotBot.getSettings().isEspEnabled()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || mc.options.hideGui) {
			return;
		}

		Camera camera = mc.gameRenderer.getMainCamera();
		camera.getViewRotationProjectionMatrix(viewProjection);
		Vec3 camPos = camera.position();

		int guiW = mc.getWindow().getGuiScaledWidth();
		int guiH = mc.getWindow().getGuiScaledHeight();
		double range = zealotBot.getSettings().getScanRange();
		double fadeStart = range * 0.75;
		Font font = mc.font;
		Candidate target = zealotBot.getCurrentTarget();
		int drawn = 0;

		for (Candidate c : zealotBot.getLastCandidates()) {
			boolean isTarget = target != null && target.entityId() == c.entityId();
			Entity live = mc.level.getEntity(c.entityId());
			if (live == null || !live.isAlive() || c.distance() > range) {
				continue;
			}

			AABB box = live.getBoundingBox();
			boolean anyValid = false;
			double minX = Double.MAX_VALUE;
			double minY = Double.MAX_VALUE;
			double maxX = -Double.MAX_VALUE;
			double maxY = -Double.MAX_VALUE;
			for (int i = 0; i < 8; i++) {
				double wx = (i & 1) == 0 ? box.minX : box.maxX;
				double wy = (i & 2) == 0 ? box.minY : box.maxY;
				double wz = (i & 4) == 0 ? box.minZ : box.maxZ;
				if (!ScreenProjection.projectInto(viewProjection, projOut, wx, wy, wz, camPos, guiW, guiH, projScreen)) {
					continue;
				}
				anyValid = true;
				if (projScreen[0] < minX) minX = projScreen[0];
				if (projScreen[0] > maxX) maxX = projScreen[0];
				if (projScreen[1] < minY) minY = projScreen[1];
				if (projScreen[1] > maxY) maxY = projScreen[1];
			}
			if (!anyValid || maxX < 0 || minX > guiW || maxY < 0 || minY > guiH) {
				continue;
			}
			if (drawn >= MAX_DRAWN && !isTarget) {
				continue;
			}

			boolean isSpecial = c.type() == ZealotType.SPECIAL && MacroConfig.get().specialEspHighlight;
			int baseColor = isTarget ? rgbTarget() : (isSpecial ? rgbSpecial() : rgbNormal());
			int alphaMax = isTarget ? ALPHA_TARGET_MAX : (isSpecial ? ALPHA_SPECIAL_MAX : ALPHA_NORMAL_MAX);
			int alpha = alphaFor(c.distance(), range, fadeStart, alphaMax);
			int lineColor = GuiPaint.withAlpha(baseColor, alpha);

			drawCorners(graphics, minX, minY, maxX, maxY, isTarget ? 2 : 1, lineColor,
					isTarget ? TARGET_CORNER_LEN_SCALE : 1.0);

			if (isTarget) {
				int cx = (int) Math.round((minX + maxX) / 2.0);
				int labelY = (int) Math.round(minY) - font.lineHeight * 2 - 3;
				String tag = c.clusterSize() > 1 ? "TARGET ×" + Math.min(3, c.clusterSize()) : "TARGET";
				drawCentered(graphics, font, UiFont.text(tag), cx, labelY, lineColor);
				drawCentered(graphics, font, UiFont.small(String.format(Locale.ROOT, "%.1fm", c.distance())),
						cx, labelY + font.lineHeight + 1, lineColor);
			}
			drawn++;
		}
	}

	private static void drawCorners(GuiGraphicsExtractor graphics, double minX, double minY, double maxX, double maxY,
			int lineWidth, int color, double lenScale) {
		double len = Math.max(3.0, Math.min(Math.min(maxX - minX, maxY - minY) * 0.22, 14.0)) * lenScale;
		int ix1 = (int) Math.round(minX);
		int iy1 = (int) Math.round(minY);
		int ix2 = (int) Math.round(maxX);
		int iy2 = (int) Math.round(maxY);
		int ilen = (int) Math.round(len);
		int lw = Math.max(1, lineWidth);

		graphics.fill(ix1, iy1, ix1 + ilen, iy1 + lw, color);
		graphics.fill(ix1, iy1, ix1 + lw, iy1 + ilen, color);
		graphics.fill(ix2 - ilen, iy1, ix2, iy1 + lw, color);
		graphics.fill(ix2 - lw, iy1, ix2, iy1 + ilen, color);
		graphics.fill(ix2 - ilen, iy2 - lw, ix2, iy2, color);
		graphics.fill(ix2 - lw, iy2 - ilen, ix2, iy2, color);
		graphics.fill(ix1, iy2 - lw, ix1 + ilen, iy2, color);
		graphics.fill(ix1, iy2 - ilen, ix1 + lw, iy2, color);
	}

	private static void drawCentered(GuiGraphicsExtractor graphics, Font font, Component text, int cx, int y, int color) {
		if (y < 0) return;
		graphics.text(font, text, (int) (cx - font.width(text) / 2.0), y, color, false);
	}

	private static int alphaFor(double distance, double range, double fadeStart, int maxAlpha) {
		double factor = distance <= fadeStart ? 1.0
				: range <= fadeStart ? 0.0 : 1.0 - (distance - fadeStart) / (range - fadeStart);
		return (int) Math.round(maxAlpha * Math.max(0.25, factor));
	}
}
