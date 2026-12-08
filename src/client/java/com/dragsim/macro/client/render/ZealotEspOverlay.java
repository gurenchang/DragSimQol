package com.dragsim.macro.client.render;

import com.dragsim.macro.client.combat.ZealotController;
import com.dragsim.macro.client.combat.ZealotTarget.Candidate;
import com.dragsim.macro.client.combat.ZealotType;
import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.gui.GuiPaint;
import com.dragsim.macro.client.gui.GuiTheme;
import com.dragsim.macro.client.gui.UiFont;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * Modern, interpolated 3D + obsidian-glass HUD ESP for Zealots (replaces the dated 2D corner-bracket ESP).
 *
 * Visual hierarchy (all accent-reactive via {@link GuiTheme}, zero 20 TPS stutter via entity interpolation):
 *   - Ambient Zealots: clean 3D ground halo ring + subtle 3D corner L-brackets (Modern 3D) or halo only (Minimal).
 *   - Active Target:   holographic translucent lock shell, layered glowing 3D corners, pulsing ground ring,
 *                      thin bounce-cluster tether lines to nearby bounce mobs, and a sleek glass pill badge + HP bar.
 *   - Special Zealot:  high-visibility accent shell, double ground halo, slender vertical light beam, and glass pill.
 *
 * Hidden automatically in Recording Mode via {@code StealthMode}.
 */
public final class ZealotEspOverlay implements HudElement {
	private static final int MAX_DRAWN = 22;
	private static final long PULSE_PERIOD_MS = 1_500L;
	private static final double SPECIAL_BEAM_HEIGHT = 18.0;
	private static final double BOX_INFLATE = 0.04;
	private static final double CORNER_FRAC_AMBIENT = 0.20;
	private static final double CORNER_FRAC_TARGET = 0.28;
	private static final int RING_SEGMENTS = 18;

	private final ZealotController zealotBot;

	// Zero-allocation scratch buffers
	private final double[] box = new double[6];
	private final double[][] corners = new double[8][3];
	private final Matrix4f viewProjection = new Matrix4f();
	private final Vector4f projOut = new Vector4f();
	private final double[] projScreen = new double[2];

	public ZealotEspOverlay(ZealotController zealotBot) {
		this.zealotBot = zealotBot;
	}

	private boolean isEnabled() {
		return MacroConfig.get().getEspMode() != EspMode.OFF && zealotBot.getSettings().isEspEnabled();
	}

	// ==================================================================== 3D world pass (BEFORE_GIZMOS)

	public void renderWorld(LevelRenderContext ctx) {
		if (!isEnabled()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || mc.options.hideGui) return;
		List<Candidate> candidates = zealotBot.getLastCandidates();
		if (candidates.isEmpty()) return;
		Vec3 cam = ctx.levelState().cameraRenderState.pos;
		if (cam == null) return;

		EspMode mode = MacroConfig.get().getEspMode();
		boolean minimal = (mode == EspMode.MINIMAL);
		boolean specialHighlight = MacroConfig.get().specialEspHighlight;
		double range = zealotBot.getSettings().getScanRange();
		double fadeStart = range * 0.72;
		double clusterRadSq = Math.pow(zealotBot.getSettings().getClusterRadius(), 2.0);
		Candidate target = zealotBot.getCurrentTarget();

		float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		long now = MacroClock.nowMs();
		double pulse = 0.5 + 0.5 * Math.sin(2.0 * Math.PI * (now % PULSE_PERIOD_MS) / (double) PULSE_PERIOD_MS);
		float base = mc.getWindow().getAppropriateLineWidth();

		PoseStack.Pose pose = ctx.poseStack().last();
		MultiBufferSource.BufferSource buffers = ctx.bufferSource();

		// Pass 1: Translucent holographic fills (active target, Special Zealot, very subtle ambient tint in Modern)
		VertexConsumer quads = buffers.getBuffer(WorldRender.QUADS_SEE_THROUGH);
		int drawnQuads = 0;
		for (Candidate c : candidates) {
			boolean isTarget = target != null && target.entityId() == c.entityId();
			boolean isSpecial = c.type() == ZealotType.SPECIAL && specialHighlight;
			if (minimal && !isTarget && !isSpecial) continue;
			if (drawnQuads >= MAX_DRAWN && !isTarget && !isSpecial) continue;
			Entity live = mc.level.getEntity(c.entityId());
			if (live == null || !live.isAlive() || c.distance() > range) continue;

			double fade = distanceFade(c.distance(), range, fadeStart);
			setInterpolatedBox(live, partial, cam);
			if (isSpecial) {
				WorldRender.drawBoxFaces(quads, pose, corners,
						WorldRender.argb(GuiTheme.ESP_SPECIAL, (0x26 + 0x1A * pulse) * fade));
			} else if (isTarget) {
				WorldRender.drawBoxFaces(quads, pose, corners,
						WorldRender.argb(GuiTheme.ESP_TARGET, (0x22 + 0x16 * pulse) * fade));
			} else {
				// Very gentle translucent glass tint on ambient mobs in Modern 3D mode
				WorldRender.drawBoxFaces(quads, pose, corners,
						WorldRender.argb(GuiTheme.ESP_NORMAL, 0x10 * fade));
			}
			drawnQuads++;
		}
		buffers.endBatch(WorldRender.QUADS_SEE_THROUGH);

		// Pass 2: Layered glowing lines, ground halos, 3D corner accents, Special beam, and FoT bounce tethers
		VertexConsumer lines = buffers.getBuffer(WorldRender.LINES_SEE_THROUGH);
		Vec3 targetCenter = null;
		int drawn = 0;

		for (Candidate c : candidates) {
			boolean isTarget = target != null && target.entityId() == c.entityId();
			boolean isSpecial = c.type() == ZealotType.SPECIAL && specialHighlight;
			if (drawn >= MAX_DRAWN && !isTarget && !isSpecial) continue;
			Entity live = mc.level.getEntity(c.entityId());
			if (live == null || !live.isAlive() || c.distance() > range) continue;

			double fade = distanceFade(c.distance(), range, fadeStart);
			Vec3 pos = live.getPosition(partial);
			double gx = pos.x - cam.x;
			double gy = pos.y + 0.04 - cam.y;
			double gz = pos.z - cam.z;
			double halfW = Math.max(0.32, live.getBbWidth() * 0.55);

			if (isSpecial) {
				setInterpolatedBox(live, partial, cam);
				int col = GuiTheme.ESP_SPECIAL;
				// Soft glow + bright full edges + white-accent 3D corners
				WorldRender.drawBoxEdges(lines, pose, corners,
						WorldRender.argb(col, (0x48 + 0x22 * pulse) * fade), base * 4.2F);
				WorldRender.drawBoxEdges(lines, pose, corners,
						WorldRender.argb(col, 0xEC * fade), base * 1.5F);
				WorldRender.drawCornerBrackets(lines, pose, corners, CORNER_FRAC_TARGET,
						WorldRender.argb(0xFFF5EDFF, 0xF5 * fade), base * 2.1F);
				// Double pulsing ground halo
				WorldRender.drawRing(lines, pose, gx, gy, gz, halfW + 0.16, RING_SEGMENTS,
						WorldRender.argb(col, 0xE8 * fade), base * 1.8F);
				WorldRender.drawRing(lines, pose, gx, gy, gz, halfW + 0.34 + 0.16 * pulse, RING_SEGMENTS,
						WorldRender.argb(col, (0x60 + 0x30 * (1.0 - pulse)) * fade), base * 2.6F);
				// Slender vertical light beacon beam (tapers smoothly skyward)
				double topY = pos.y + live.getBbHeight() - cam.y;
				WorldRender.segment(lines, pose, gx, topY, gz, gx, topY + SPECIAL_BEAM_HEIGHT, gz,
						WorldRender.argb(col, 0x38 * fade), base * 5.0F);
				WorldRender.segment(lines, pose, gx, topY, gz, gx, topY + SPECIAL_BEAM_HEIGHT * 0.72, gz,
						WorldRender.argb(0xFFF5EDFF, 0x9C * fade), base * 1.4F);
			} else if (isTarget) {
				setInterpolatedBox(live, partial, cam);
				int col = GuiTheme.ESP_TARGET;
				targetCenter = pos.add(0.0, live.getBbHeight() * 0.52, 0.0);
				// Target lock holographic frame: soft aura + crisp edges + luminous 3D brackets
				WorldRender.drawBoxEdges(lines, pose, corners,
						WorldRender.argb(col, (0x34 + 0x1A * pulse) * fade), base * 4.4F);
				WorldRender.drawBoxEdges(lines, pose, corners,
						WorldRender.argb(GuiTheme.ACCENT_BRIGHT, (0xAE + 0x34 * pulse) * fade), base * 1.2F);
				WorldRender.drawCornerBrackets(lines, pose, corners, CORNER_FRAC_TARGET,
						WorldRender.argb(0xFFF5EDFF, 0xF0 * fade), base * 2.0F);
				// Breathing double ground ring
				WorldRender.drawRing(lines, pose, gx, gy, gz, halfW + 0.14, RING_SEGMENTS,
						WorldRender.argb(GuiTheme.ACCENT_BRIGHT, 0xDC * fade), base * 1.7F);
				WorldRender.drawRing(lines, pose, gx, gy, gz, halfW + 0.30 + 0.12 * pulse, RING_SEGMENTS,
						WorldRender.argb(col, (0x4A + 0x26 * (1.0 - pulse)) * fade), base * 2.6F);
			} else {
				int col = GuiTheme.ESP_NORMAL;
				// Sleek ground halo ring (clean & uncluttered)
				WorldRender.drawRing(lines, pose, gx, gy, gz, halfW + 0.08, 14,
						WorldRender.argb(col, 0x8C * fade), base * 1.3F);
				if (!minimal) {
					setInterpolatedBox(live, partial, cam);
					WorldRender.drawCornerBrackets(lines, pose, corners, CORNER_FRAC_AMBIENT,
							WorldRender.argb(col, 0x9C * fade), base * 1.25F);
				}
			}
			drawn++;
		}

		// Bounce-cluster tether lines: connect active target to up to 2 nearby FoT bounce targets
		if (target != null && targetCenter != null) {
			int linked = 0;
			int tetherGlow = WorldRender.argb(GuiTheme.ACCENT, 0x36);
			int tetherCore = WorldRender.argb(GuiTheme.ACCENT_BRIGHT, 0x96);
			for (Candidate other : candidates) {
				if (linked >= 2) break;
				if (other.entityId() == target.entityId()) continue;
				double dx = other.x() - target.x();
				double dy = other.y() - target.y();
				double dz = other.z() - target.z();
				if (dx * dx + dy * dy + dz * dz > clusterRadSq) continue;
				Entity oLive = mc.level.getEntity(other.entityId());
				if (oLive == null || !oLive.isAlive()) continue;
				Vec3 oCenter = oLive.getPosition(partial).add(0.0, oLive.getBbHeight() * 0.52, 0.0);
				WorldRender.segment(lines, pose,
						targetCenter.x - cam.x, targetCenter.y - cam.y, targetCenter.z - cam.z,
						oCenter.x - cam.x, oCenter.y - cam.y, oCenter.z - cam.z,
						tetherGlow, base * 3.6F);
				WorldRender.segment(lines, pose,
						targetCenter.x - cam.x, targetCenter.y - cam.y, targetCenter.z - cam.z,
						oCenter.x - cam.x, oCenter.y - cam.y, oCenter.z - cam.z,
						tetherCore, base * 1.25F);
				linked++;
			}
		}

		buffers.endBatch(WorldRender.LINES_SEE_THROUGH);
	}

	// ==================================================================== HUD pass (minimal glass pills)

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
		if (!isEnabled()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || mc.options.hideGui) return;
		List<Candidate> candidates = zealotBot.getLastCandidates();
		if (candidates.isEmpty()) return;

		Camera camera = mc.gameRenderer.getMainCamera();
		camera.getViewRotationProjectionMatrix(viewProjection);
		Vec3 camPos = camera.position();
		int guiW = mc.getWindow().getGuiScaledWidth();
		int guiH = mc.getWindow().getGuiScaledHeight();
		float partial = delta.getGameTimeDeltaPartialTick(false);
		Font font = mc.font;

		double range = zealotBot.getSettings().getScanRange();
		boolean specialHighlight = MacroConfig.get().specialEspHighlight;
		Candidate target = zealotBot.getCurrentTarget();

		for (Candidate c : candidates) {
			boolean isTarget = target != null && target.entityId() == c.entityId();
			boolean isSpecial = c.type() == ZealotType.SPECIAL && specialHighlight;
			if (!isTarget && !isSpecial) continue;

			Entity live = mc.level.getEntity(c.entityId());
			if (live == null || !live.isAlive() || c.distance() > range) continue;

			Vec3 pos = live.getPosition(partial);
			double headY = pos.y + live.getBbHeight() + 0.42;
			if (!ScreenProjection.projectInto(viewProjection, projOut,
					pos.x, headY, pos.z, camPos, guiW, guiH, projScreen)) {
				continue;
			}
			double sx = projScreen[0];
			double sy = projScreen[1];
			if (sx < -80 || sx > guiW + 80 || sy < -30 || sy > guiH + 30) continue;

			drawGlassPill(g, font, sx, sy, c, isTarget, isSpecial);
		}
	}

	private static void drawGlassPill(GuiGraphicsExtractor g, Font font, double cx, double bottomY,
			Candidate c, boolean isTarget, boolean isSpecial) {
		String prefix;
		int accentRgb;
		if (isSpecial) {
			prefix = "SPECIAL";
			accentRgb = GuiTheme.ESP_SPECIAL;
		} else {
			prefix = c.clusterSize() > 1 ? "TARGET ×" + Math.min(3, c.clusterSize()) : "TARGET";
			accentRgb = GuiTheme.ACCENT_BRIGHT;
		}
		Component labelComp = UiFont.small(prefix);
		Component distComp = UiFont.small(String.format(Locale.ROOT, " %.1fm", c.distance()));

		int padX = 6;
		int padY = 3;
		boolean hasHp = c.hasHp();
		int textW = font.width(labelComp) + font.width(distComp);
		int pillW = Math.max(44, textW + padX * 2);
		int pillH = padY * 2 + UiFont.SMALL_H + (hasHp ? 5 : 0);

		int x = (int) Math.round(cx - pillW / 2.0);
		int y = (int) Math.round(bottomY - pillH - 4.0);
		if (y < 2) y = 2;

		int bg = GuiPaint.withAlpha(GuiTheme.PANEL, 0xD2);
		int border = GuiPaint.withAlpha(accentRgb, isSpecial ? 0xEE : 0xC8);
		GuiPaint.roundedRectOutlined(g, x, y, pillW, pillH, 4.0f, bg, border);

		int textX = x + (pillW - textW) / 2;
		int textY = y + padY;
		g.text(font, labelComp, textX, textY, GuiPaint.withAlpha(accentRgb, 0xFF), false);
		g.text(font, distComp, textX + font.width(labelComp), textY, GuiTheme.TEXT_SECONDARY, false);

		if (hasHp) {
			float frac = Math.max(0f, Math.min(1f, c.currentHp() / (float) c.maxHp()));
			int barX = x + padX;
			int barY = textY + UiFont.SMALL_H + 2;
			int barW = pillW - padX * 2;
			GuiPaint.roundedRect(g, barX, barY, barW, 2, 1.0f, GuiTheme.SLIDER_TRACK);
			if (barW * frac >= 1f) {
				GuiPaint.roundedRect(g, barX, barY, barW * frac, 2, 1.0f,
						GuiPaint.withAlpha(accentRgb, 0xF0));
			}
		}
	}

	private void setInterpolatedBox(Entity live, float partial, Vec3 cam) {
		Vec3 pos = live.getPosition(partial);
		AABB raw = live.getBoundingBox();
		double dx = pos.x - live.getX();
		double dy = pos.y - live.getY();
		double dz = pos.z - live.getZ();
		box[0] = raw.minX + dx;
		box[1] = raw.minY + dy;
		box[2] = raw.minZ + dz;
		box[3] = raw.maxX + dx;
		box[4] = raw.maxY + dy;
		box[5] = raw.maxZ + dz;
		WorldRender.setBoxCorners(corners, box, BOX_INFLATE, cam);
	}

	private static double distanceFade(double distance, double range, double fadeStart) {
		if (distance <= fadeStart) return 1.0;
		if (range <= fadeStart) return 0.25;
		return Math.max(0.25, 1.0 - (distance - fadeStart) / (range - fadeStart));
	}
}
