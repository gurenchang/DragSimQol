package com.dragsim.macro.client.gui;

import com.dragsim.macro.client.alert.AlertMonitor;
import com.dragsim.macro.client.combat.ZealotSettings;
import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.gui.GuiWidgets.ButtonSetting;
import com.dragsim.macro.client.gui.GuiWidgets.InfoSetting;
import com.dragsim.macro.client.gui.GuiWidgets.Setting;
import com.dragsim.macro.client.render.Cosmetics;
import com.dragsim.macro.client.render.EspMode;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Declarative page builders for the Settings group (Visuals, Misc). */
final class SettingsPages {
	private static final String[] ACCENT_LABELS = Arrays.stream(GuiTheme.Accent.values())
			.map(a -> a.label).toArray(String[]::new);
	private static final String[] CAPE_LABELS = Arrays.stream(Cosmetics.Cape.values())
			.map(c -> c.label).toArray(String[]::new);
	private static final String[] ESP_LABELS = Arrays.stream(EspMode.values())
			.map(m -> m.label).toArray(String[]::new);

	private final GuiPageContext ctx;

	SettingsPages(GuiPageContext ctx) {
		this.ctx = ctx;
	}

	void buildVisuals(List<Setting> s) {
		ZealotSettings zealotSettings = ctx.zealotController.getSettings();
		s.add(ctx.header("Recording mode"));
		s.add(ctx.configToggle("Recording Mode",
				"Show nothing from the mod on screen: HUD, highlight, chat, toasts, flash, cosmetics and fullbright (Dragon Spawn Timer and mining spot waypoints stay visible). Macros and alerts keep running",
				c -> c.stealthMode, (c, v) -> c.stealthMode = v));
		s.add(ctx.configToggle("Desktop Alerts While Recording",
				"In recording mode, still send alerts as desktop notifications (outside the game window)",
				c -> c.stealthDesktopAlerts, (c, v) -> c.stealthDesktopAlerts = v));

		s.add(ctx.header("Visuals"));
		s.add(ctx.dropdown("Theme Color", "Accent colour of the GUI, HUD, ESP and highlights", ACCENT_LABELS,
				() -> GuiTheme.accent().label, v -> {
					GuiTheme.Accent accent = GuiTheme.Accent.fromName(v);
					GuiTheme.apply(accent);
					ctx.updateConfig(c -> c.themeAccent = accent.name());
				}));
		s.add(ctx.dropdown("Zealot ESP",
				"Modern 3D halos, glowing target lock, bounce tethers, Special beam and glass pill tags",
				ESP_LABELS,
				() -> zealotSettings.isEspEnabled() ? MacroConfig.get().getEspMode().label : EspMode.OFF.label,
				v -> {
					EspMode mode = EspMode.fromLabelOrName(v);
					MacroConfig.get().setEspMode(mode);
					zealotSettings.setEspEnabled(mode != EspMode.OFF);
				}));
		s.add(ctx.checkedToggle("Zealot Path Visualizer",
				"Render the 3D A* path ribbon, jump markers and AOTE warp trajectory arc in the world",
				zealotSettings::isShowPathVisualizer, zealotSettings::setShowPathVisualizer));
		s.add(ctx.configToggle("Special Highlight", "Purple highlight for Special Zealots",
				c -> c.specialEspHighlight, (c, v) -> c.specialEspHighlight = v));
		s.add(ctx.configToggle("Target Highlight", "Glowing outline on the block the macro is mining",
				c -> c.targetBlockHighlight, (c, v) -> c.targetBlockHighlight = v));
		s.add(ctx.configToggle("Dragon Spawn Timer",
				"After the 8th Summoning Eye: countdown to the dragon under the crosshair. Also shown in recording mode",
				c -> c.dragonSpawnTimer, (c, v) -> c.dragonSpawnTimer = v));
		s.add(ctx.configToggle("Dragon Spawn Marker",
				"With the timer: mark the exact point where the dragon appears, with a beam up from the altar",
				c -> c.dragonSpawnMarker, (c, v) -> c.dragonSpawnMarker = v));
		s.add(ctx.configToggle("Amethyst Waypoint",
				"Marks the best Amethyst Block spot (-673, -6, -300); fades out as you arrive. Also shown in recording mode",
				c -> c.amethystWaypoint, (c, v) -> c.amethystWaypoint = v));
		s.add(ctx.configToggle("Crying Obsidian Waypoint",
				"Marks the best Crying Obsidian spot (-608, 161, -319); fades out as you arrive. Also shown in recording mode",
				c -> c.cryingObsidianWaypoint, (c, v) -> c.cryingObsidianWaypoint = v));
		s.add(new InfoSetting("Route Display", "Configured on the Route Walker page",
				() -> ctx.routeWalkerController.getSettings().isShowRoute() ? "ON" : "OFF"));

		s.add(ctx.header("Cosmetics"));
		s.add(ctx.dropdown("Cape", "Preset cape on your player. Only you can see it", CAPE_LABELS,
				() -> Cosmetics.Cape.fromName(MacroConfig.get().cosmeticCape).label,
				v -> ctx.updateConfig(c -> c.cosmeticCape = Cosmetics.Cape.fromName(v).name())));
		s.add(ctx.configToggle("China Hat", "Cone hat in the theme colour on your player. Only you can see it",
				c -> c.cosmeticChinaHat, (c, v) -> c.cosmeticChinaHat = v));

		s.add(ctx.header("HUD"));
		s.add(ctx.configToggle("Mining Bot HUD",
				"Status card while the Mining Bot runs: mined count and rate, profit, drill ability and fuel",
				c -> c.miningBotHud, (c, v) -> c.miningBotHud = v));
		s.add(ctx.checkedToggle("Zealot Bot HUD",
				"Status card while the Zealot Bot runs: kills, kills/min, Summoning Eyes, casts and mana",
				zealotSettings::isHudEnabled, zealotSettings::setHudEnabled));
		s.add(ctx.configToggle("On-screen Toasts", "Show macro status messages and alerts at the bottom right",
				c -> c.toastNotifications, (c, v) -> c.toastNotifications = v));
		s.add(ctx.configToggle("Chat Messages",
				"Also print macro status messages in chat (command replies always do)",
				c -> c.chatNotifications, (c, v) -> c.chatNotifications = v));
	}

	void buildMisc(List<Setting> s) {
		s.add(ctx.header("Client display"));
		s.add(ctx.configToggle("Fullbright", "Brighten dark areas for this client",
				c -> c.fullbrightEnabled, (c, v) -> c.fullbrightEnabled = v));
		s.add(ctx.configToggle("Hide Hit Particles", "Hide the bits of block that fly off while you hit a block",
				c -> c.hideBlockHitParticles, (c, v) -> c.hideBlockHitParticles = v));
		s.add(ctx.configToggle("Hide Break Particles", "Hide the burst of block bits when a block breaks",
				c -> c.hideBlockBreakParticles, (c, v) -> c.hideBlockBreakParticles = v));

		s.add(ctx.header("Mining"));
		s.add(ctx.configToggle("Break Reset Fix",
				"Keep mining when the server updates your held drill instead of restarting the block",
				c -> c.breakResetFix, (c, v) -> c.breakResetFix = v));

		s.add(ctx.header("Macros"));
		s.add(ctx.configToggle("Stop Inertia",
				"On a manual macro stop, let the view turn slow to a halt instead of freezing",
				c -> c.stopInertia, (c, v) -> c.stopInertia = v));

		s.add(ctx.header("Desktop alerts"));
		s.add(ctx.configToggleRebuild("Nearby Player", "While a macro runs: notify when a player comes close",
				c -> c.alertNearbyPlayer, (c, v) -> c.alertNearbyPlayer = v));
		if (MacroConfig.get().alertNearbyPlayer) {
			s.add(ctx.configSlider("Alert Radius", "Distance that counts as nearby", 5, 64, 1,
					c -> c.alertRadius, (c, v) -> c.alertRadius = v,
					v -> String.format(Locale.ROOT, "%.0f blocks", v)));
		}
		s.add(ctx.configToggle("Name Mention",
				"While a macro runs: notify when your name is said in chat, or on a direct message",
				c -> c.alertMention, (c, v) -> c.alertMention = v));
		s.add(ctx.configToggleRebuild("Rotation Check",
				"While a macro runs: notify when the server turns your view (e.g. staff /tp or /rotate)",
				c -> c.alertRotation, (c, v) -> c.alertRotation = v));
		if (MacroConfig.get().alertRotation) {
			s.add(ctx.configSlider("Rotation Threshold", "Smallest server-forced view change that alerts", 1, 90, 1,
					c -> c.alertRotationThreshold, (c, v) -> c.alertRotationThreshold = v,
					v -> String.format(Locale.ROOT, "%.0f°", v)));
		}
		s.add(ctx.configToggleRebuild("TP Check",
				"While a macro runs: notify when the server teleports you (e.g. staff /tp)",
				c -> c.alertTeleport, (c, v) -> c.alertTeleport = v));
		if (MacroConfig.get().alertTeleport) {
			s.add(ctx.configSlider("TP Distance", "Smallest server teleport that alerts", 0.5, 20, 0.5,
					c -> c.alertTeleportThreshold, (c, v) -> c.alertTeleportThreshold = v,
					v -> String.format(Locale.ROOT, "%.1f blocks", v)));
		}
		s.add(ctx.configToggle("Slot Check", "While a macro runs: notify when the server switches your hotbar slot",
				c -> c.alertHeldSlot, (c, v) -> c.alertHeldSlot = v));
		s.add(ctx.configToggle("Held Item Check",
				"While a macro runs: notify when the server replaces or removes the item in your hand",
				c -> c.alertHeldItem, (c, v) -> c.alertHeldItem = v));
		s.add(ctx.configToggle("Knockback Check", "While a macro runs: notify when the server pushes you without damage",
				c -> c.alertKnockback, (c, v) -> c.alertKnockback = v));
		s.add(ctx.configToggle("Staff Check",
				"Notify on a staff check message (\"QUICK CHECK!\"); mid-macro also on instance chat (\"Instance >\") or a server GUI opening",
				c -> c.alertStaffCheck, (c, v) -> c.alertStaffCheck = v));
		s.add(ctx.configToggleRebuild("New Entity Check",
				"While mining: notify when an entity spawns next to you (e.g. a staff check casting Giant's Sword)",
				c -> c.alertNewEntity, (c, v) -> c.alertNewEntity = v));
		if (MacroConfig.get().alertNewEntity) {
			s.add(ctx.configSlider("Entity Radius", "Horizontal distance that counts as next to you", 4, 48, 1,
					c -> c.alertNewEntityRadius, (c, v) -> c.alertNewEntityRadius = v,
					v -> String.format(Locale.ROOT, "%.0f blocks", v)));
		}
		s.add(ctx.configToggleRebuild("Item Drop Check",
				"While a macro runs: notify when an item drops next to you (drops normally go straight to your inventory)",
				c -> c.alertItemDrop, (c, v) -> c.alertItemDrop = v));
		if (MacroConfig.get().alertItemDrop) {
			s.add(ctx.configSlider("Item Radius", "Horizontal distance that counts as next to you", 4, 48, 1,
					c -> c.alertItemDropRadius, (c, v) -> c.alertItemDropRadius = v,
					v -> String.format(Locale.ROOT, "%.0f blocks", v)));
		}
		s.add(ctx.configToggle("Particle Check",
				"While mining: notify when the server shows particles next to you (e.g. a staff check with End Rune particles)",
				c -> c.alertParticle, (c, v) -> c.alertParticle = v));
		s.add(ctx.configToggle("Sound Check",
				"While mining: notify when the server plays a sound next to you other than block breaks and XP pickups",
				c -> c.alertSound, (c, v) -> c.alertSound = v));
		s.add(ctx.configToggle("Mining Stall",
				"While the Mining Bot runs: notify when no block was mined for 3 seconds, refuels aside (15 s with nothing left to mine)",
				c -> c.alertMiningStall, (c, v) -> c.alertMiningStall = v));
		s.add(ctx.configToggle("Block Check",
				"While the Mining Bot runs: notify when a block next to you turns into something other than the target, air or bedrock",
				c -> c.alertBlockChange, (c, v) -> c.alertBlockChange = v));
		s.add(ctx.configToggle("Effect Check",
				"While a macro runs: notify when the server gives you a new harmful effect (blindness, levitation ...)",
				c -> c.alertEffect, (c, v) -> c.alertEffect = v));
		s.add(ctx.configToggle("Damage Check", "While mining: notify when you take damage",
				c -> c.alertDamage, (c, v) -> c.alertDamage = v));
		s.add(ctx.configToggle("World Change",
				"Notify when a running macro stops because of a world change, respawn, death or disconnect",
				c -> c.alertWorldChange, (c, v) -> c.alertWorldChange = v));
		s.add(ctx.configToggle("Macro Stopped",
				"Notify when a macro stops by itself (out of fuel, stuck, a GUI opened ...)",
				c -> c.alertMacroStopped, (c, v) -> c.alertMacroStopped = v));
		s.add(ctx.configToggle("Screen Flash", "Pulse the screen edge red when an alert fires",
				c -> c.alertScreenFlash, (c, v) -> c.alertScreenFlash = v));
		s.add(new ButtonSetting("Test Alert", "Send a test alert (desktop notification, flash and toast)", "Test",
				() -> { AlertMonitor alerts = AlertMonitor.get(); if (alerts != null) alerts.test(); }));
	}
}
