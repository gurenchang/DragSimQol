package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.gui.GuiPaint;
import com.dragsim.macro.client.gui.GuiTheme;
import com.dragsim.macro.client.gui.UiFont;
import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * Compact status card for the Zealot Bot (matches {@code MiningBotHud} styling).
 * Registered behind {@code StealthMode.hide(...)} so recording mode hides it completely.
 */
public final class ZealotHud implements HudElement {
	private static final int X = 10;
	private static final int Y = 10;
	private static final int WIDTH = 152;
	private static final int PAD_X = 9;
	private static final int PAD_Y = 7;
	private static final long LINGER_MS = 2_500L;
	private static final long FADE_MS = 260L;

	private final ZealotController bot;

	public ZealotHud(ZealotController bot) {
		this.bot = bot;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || mc.options.hideGui) return;
		if (!bot.getSettings().isHudEnabled()) return;
		ZealotStats stats = bot.getStats();
		if (!bot.isActive() && !stats.hasSession()) return;

		long now = MacroClock.nowMs();
		float alpha = 1.0f;
		if (!bot.isActive()) {
			long sinceStop = now - stats.stoppedAt();
			if (sinceStop >= LINGER_MS) return;
			if (sinceStop > LINGER_MS - FADE_MS) {
				alpha = Math.max(0f, (LINGER_MS - sinceStop) / (float) FADE_MS);
			}
		}

		Font font = mc.font;
		boolean hasMana = stats.hasMana();
		int h = PAD_Y * 2 + UiFont.BODY_H + 6 + UiFont.BODY_H + 4 + UiFont.SMALL_H + (hasMana ? 14 : 0);

		GuiPaint.shadow(g, X, Y, WIDTH, h, GuiTheme.CARD_RADIUS, 4, Math.round(90 * alpha));
		GuiPaint.roundedRectOutlined(g, X, Y, WIDTH, h, GuiTheme.CARD_RADIUS,
				GuiPaint.mulAlpha(GuiTheme.PANEL, alpha * 0.90f),
				GuiPaint.mulAlpha(GuiTheme.BORDER, alpha));

		int rowY = Y + PAD_Y;
		// Header: Mode + State
		String title = bot.isShortbowActive() ? "Zealot · Bow" : "Zealot";
		String stateText = bot.isActive() ? bot.getState().name() : "STOPPED";
		int stateColor = bot.isActive() ? GuiTheme.ACCENT_BRIGHT : GuiTheme.WARNING;
		g.text(font, UiFont.text(title), X + PAD_X, rowY,
				GuiPaint.withAlpha(GuiTheme.TEXT_PRIMARY, Math.round(255 * alpha)), false);
		Component stateComp = UiFont.small(stateText);
		g.text(font, stateComp, X + WIDTH - PAD_X - font.width(stateComp), rowY + 1,
				GuiPaint.withAlpha(stateColor, Math.round(255 * alpha)), false);
		rowY += UiFont.BODY_H + 5;

		// Primary stats: Kills + rate | Eyes
		double kpm = stats.killsPerMinute(now);
		String killLine = kpm > 0
				? String.format(Locale.ROOT, "%d kills (%.0f/m)", stats.kills(), kpm)
				: stats.kills() + " kills";
		g.text(font, UiFont.text(killLine), X + PAD_X, rowY,
				GuiPaint.withAlpha(GuiTheme.TEXT_PRIMARY, Math.round(255 * alpha)), false);
		Component eyeComp = UiFont.small(stats.eyes() + " eyes");
		g.text(font, eyeComp, X + WIDTH - PAD_X - font.width(eyeComp), rowY + 1,
				GuiPaint.withAlpha(GuiTheme.ACCENT_BRIGHT, Math.round(255 * alpha)), false);
		rowY += UiFont.BODY_H + 4;

		// Secondary row: duration + casts/shots + warps
		String shotUnit = bot.isShortbowActive() ? " shots" : " casts";
		String subLeft = ZealotStats.duration(stats.elapsedMs(now))
				+ " · " + stats.casts() + shotUnit + " · " + stats.warps() + " tp";
		g.text(font, UiFont.small(subLeft), X + PAD_X, rowY,
				GuiPaint.withAlpha(GuiTheme.TEXT_SECONDARY, Math.round(255 * alpha)), false);
		rowY += UiFont.SMALL_H + 4;

		// Optional live Mana bar
		if (hasMana) {
			float frac = Math.max(0f, Math.min(1f, stats.manaCurrent() / (float) stats.manaMax()));
			int barW = WIDTH - PAD_X * 2;
			GuiPaint.roundedRect(g, X + PAD_X, rowY + 4, barW, 3, 1.5f,
					GuiPaint.mulAlpha(GuiTheme.SLIDER_TRACK, alpha));
			if (barW * frac >= 1f) {
				GuiPaint.roundedRect(g, X + PAD_X, rowY + 4, barW * frac, 3, 1.5f,
						GuiPaint.mulAlpha(GuiTheme.ACCENT, alpha));
			}
		}
	}
}
