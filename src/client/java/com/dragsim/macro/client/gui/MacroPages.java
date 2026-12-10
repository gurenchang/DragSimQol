package com.dragsim.macro.client.gui;

import com.dragsim.macro.client.combat.ZealotController;
import com.dragsim.macro.client.combat.ZealotSettings;
import com.dragsim.macro.client.combat.ZealotWeaponMode;
import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.gui.GuiWidgets.ButtonSetting;
import com.dragsim.macro.client.gui.GuiWidgets.InfoSetting;
import com.dragsim.macro.client.gui.GuiWidgets.PageActionSetting;
import com.dragsim.macro.client.gui.GuiWidgets.Setting;
import com.dragsim.macro.client.gui.GuiWidgets.SliderSetting;
import com.dragsim.macro.client.gui.GuiWidgets.ToggleSetting;
import com.dragsim.macro.client.mining.BreakTickMeter;
import com.dragsim.macro.client.mining.MiningBotController;
import com.dragsim.macro.client.mining.MiningBotFixedAim;
import com.dragsim.macro.client.mining.MiningBotHandTremor;
import com.dragsim.macro.client.mining.MiningBotSettings;
import com.dragsim.macro.client.mining.MiningBotTarget;
import com.dragsim.macro.client.mining.MiningBotTickAim;
import com.dragsim.macro.client.route.RouteWalkerSettings;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.Minecraft;

/** Declarative page builders for the Macros group (Mining Bot, Route Walker, Combat). */
final class MacroPages {
	private static final String[] TARGET_DISPLAY_NAMES = Arrays.stream(MiningBotTarget.values())
			.map(MiningBotTarget::displayName).toArray(String[]::new);

	private final GuiPageContext ctx;

	MacroPages(GuiPageContext ctx) {
		this.ctx = ctx;
	}

	void buildMiningBot(Minecraft mc, List<Setting> s) {
		MiningBotController bot = ctx.miningBotController;
		MiningBotSettings settings = bot.getSettings();
		s.add(new PageActionSetting("Mining Bot", "Mine nearby blocks from one position",
				GuiPaint.Icon.PICKAXE, bot::isActive,
				() -> bot.isActive() ? bot.getState().name() : GuiPageContext.stopped(bot.getStopReason()),
				() -> ctx.keyName("key.dragsimmacro.obsidian_toggle"),
				() -> { ctx.prepareMacroStart(); bot.start(mc); },
				() -> bot.stop(mc, "GUI_STOP")));

		s.add(ctx.header("Target & aim"));
		s.add(ctx.dropdown("Target Block",
				"Automatic aim target; held Attack may mine crossed blocks. Large Bud: down-facing and dry only.",
				TARGET_DISPLAY_NAMES,
				() -> settings.getTarget().displayName(), value -> {
					if (!bot.changeTarget(mc, MiningBotTarget.fromDisplay(value)))
						ctx.notify("Mining Bot target save failed");
				}));
		s.add(ctx.checkedSlider("Turn Speed", "Speed of a 30° turn; smaller turns are slower, larger ones faster",
				"turn speed", MiningBotSettings.MIN_TURN_SPEED_DPS, MiningBotSettings.MAX_TURN_SPEED_DPS, 5,
				settings::getTurnSpeedDps, settings::setTurnSpeedDps,
				v -> String.format(Locale.ROOT, "%.0f deg/s", v)));

		s.add(ctx.header("Aim drift"));
		s.add(ctx.checkedToggleRebuild("Aim Drift", "Slow movement within the selected block",
				settings::isAimDriftEnabled, settings::setAimDriftEnabled));
		if (settings.isAimDriftEnabled()) {
			s.add(ctx.checkedSlider("Drift Amount", "Maximum in-block offset", "drift amount",
					MiningBotSettings.MIN_DRIFT_AMOUNT, MiningBotSettings.MAX_DRIFT_AMOUNT, 0.001,
					settings::getDriftAmount, settings::setDriftAmount,
					v -> String.format(Locale.ROOT, "%.3f blocks", v)));
		}

		s.add(ctx.header("Human aim"));
		s.add(ctx.checkedToggleRebuild("Hand Tremor", "Small irregular shake on the aim, a bit more while turning",
				settings::isHandTremorEnabled, settings::setHandTremorEnabled));
		if (settings.isHandTremorEnabled()) {
			s.add(ctx.checkedSlider("Tremor Amount", "Typical shake while holding still", "tremor amount",
					0, MiningBotHandTremor.MAX_AMOUNT_DEG, 0.01,
					settings::getTremorAmount, settings::setTremorAmount,
					v -> String.format(Locale.ROOT, "%.2f°", v)));
		}
		s.add(ctx.checkedToggle("Mouse Steps", "Turn only in whole mouse counts at your sensitivity, like a real mouse",
				settings::isMouseStepsEnabled, settings::setMouseStepsEnabled));
		s.add(ctx.checkedToggle("Natural Landing", "Land on the near side of each block at a random spot, not the same point",
				settings::isNaturalLandingEnabled, settings::setNaturalLandingEnabled));
		s.add(ctx.checkedToggle("Sweep Habits", "Prefer blocks that continue the current sweep; sometimes take the second-nearest",
				settings::isTargetHabitsEnabled, settings::setTargetHabitsEnabled));
		s.add(ctx.checkedToggle("Area Break Avoid", "Skip blocks next to one still breaking; the area break may take them anyway",
				settings::isAreaBreakAvoidEnabled, settings::setAreaBreakAvoidEnabled));

		s.add(ctx.header("Drill"));
		s.add(new ToggleSetting("Auto Ability",
				"Right-click ability on start; a 2nd click ~3s later reads the cooldown from chat for the next use",
				settings::isAutoAbilityEnabled, v -> {
					boolean ok = settings.setAutoAbilityEnabled(v);
					ctx.saveResult(ok, "Auto Ability");
					if (ok) bot.onAutoAbilityChanged(v);
				}));
		s.add(ctx.checkedToggle("Auto Refuel",
				"On \"out of fuel\": sneak + right-click with a Void Canister in the off-hand",
				settings::isAutoRefuelEnabled, settings::setAutoRefuelEnabled));

		s.add(ctx.header("Mining timing"));
		s.add(ctx.dropdown("Aim Lead Mode",
				"Starts from the real vanilla mining start; the bot begins turning before arrival. Fixed lead 0ms disables early switching.",
				new String[]{"Off", "Adaptive", "Fixed", "Tick"},
				() -> switch (settings.getAimLeadMode()) {
					case OFF -> "Off";
					case ADAPTIVE -> "Adaptive";
					case FIXED -> "Fixed";
					case TICK -> "Tick";
				}, value -> {
					MiningBotSettings.AimLeadMode mode = switch (value) {
						case "Adaptive" -> MiningBotSettings.AimLeadMode.ADAPTIVE;
						case "Fixed" -> MiningBotSettings.AimLeadMode.FIXED;
						case "Tick" -> MiningBotSettings.AimLeadMode.TICK;
						default -> MiningBotSettings.AimLeadMode.OFF;
					};
					ctx.saveResult(settings.setAimLeadMode(mode), "Aim Lead Mode");
					ctx.rebuild(GuiPage.MINING_BOT);
				}));
		if (settings.getAimLeadMode() == MiningBotSettings.AimLeadMode.ADAPTIVE) {
			s.add(ctx.checkedSlider("Adaptive Max Lead", "Upper bound for observed break timing lead",
					"Adaptive Max Lead", MiningBotSettings.MIN_LEAD_MS, MiningBotSettings.MAX_LEAD_MS, 25,
					() -> (double) settings.getMaxLeadMs(),
					v -> settings.setMaxLeadMs(Math.round(v)),
					v -> String.format(Locale.ROOT, "%.0fms", v)));
		}
		if (settings.getAimLeadMode() == MiningBotSettings.AimLeadMode.FIXED) {
			s.add(ctx.checkedSlider("Expected Break Time",
					"Expected vanilla break duration; lead is capped so at least 50ms remains before switch",
					"Expected Break Time", MiningBotSettings.MIN_FIXED_BREAK_MS, MiningBotSettings.MAX_FIXED_BREAK_MS, 50,
					() -> (double) settings.getFixedBreakMs(),
					v -> settings.setFixedBreakMs(Math.round(v)),
					v -> String.format(Locale.ROOT, "%.0fms", v)).withScrollAdjustment());
			s.add(ctx.checkedSlider("Fixed Lead", "Early switch lead; 0ms disables early switching",
					"Fixed Lead", MiningBotSettings.MIN_FIXED_LEAD_MS, MiningBotSettings.MAX_FIXED_LEAD_MS, 25,
					() -> (double) settings.getFixedLeadMs(),
					v -> settings.setFixedLeadMs(Math.round(v)),
					v -> String.format(Locale.ROOT, "%.0fms", v)).withScrollAdjustment());
		}
		if (settings.getAimLeadMode() == MiningBotSettings.AimLeadMode.TICK) {
			s.add(ctx.checkedSlider("Break Ticks",
					"Server ticks one block needs (count of crack stages); the bot moves on after this many",
					"Break Ticks", MiningBotSettings.MIN_BREAK_TICKS, MiningBotSettings.MAX_BREAK_TICKS, 1,
					() -> (double) settings.getBreakTicks(),
					v -> settings.setBreakTicks((int) Math.round(v)),
					v -> String.format(Locale.ROOT, "%.0f ticks", v)).withScrollAdjustment());
			s.add(ctx.checkedSlider("Tick Margin",
					"Extra ticks held before moving on; lower is faster, too low restarts blocks",
					"Tick Margin", MiningBotSettings.MIN_TICK_MARGIN, MiningBotSettings.MAX_TICK_MARGIN, 1,
					() -> (double) settings.getTickMargin(),
					v -> settings.setTickMargin((int) Math.round(v)),
					v -> String.format(Locale.ROOT, "+%.0f", v)).withScrollAdjustment());
			s.add(new ButtonSetting("Use Measured",
					"Set Break Ticks to the count measured from crack stages this session", "Apply",
					() -> {
						int measured = bot.getBreakMeter().measuredBreakTicks();
						if (measured <= 0) { ctx.notify("No tick measurement yet — mine a few blocks first"); return; }
						if (settings.setBreakTicks(measured)) ctx.notify("Break Ticks set to " + measured);
						else ctx.notify("Could not save Break Ticks — check the log");
					}));
		}
		s.add(ctx.checkedToggleRebuild("Mining Timeout", "Skip a target that does not break in time",
				settings::isMiningTimeoutEnabled, settings::setMiningTimeoutEnabled));
		if (settings.isMiningTimeoutEnabled()) {
			s.add(ctx.checkedSlider("Timeout Duration", "Observed break wait limit", "Timeout Duration",
					MiningBotSettings.MIN_TIMEOUT_MS, MiningBotSettings.MAX_TIMEOUT_MS, 1000,
					() -> (double) settings.getTimeoutDurationMs(),
					v -> settings.setTimeoutDurationMs(Math.round(v)),
					v -> String.format(Locale.ROOT, "%.0fs", v / 1000.0)));
		}
		s.add(new InfoSetting("Timing Status",
				"Timer starts when mining begins; switching starts a turn, not arrival at the next block.",
				() -> switch (settings.getAimLeadMode()) {
					case OFF -> "OFF";
					case ADAPTIVE -> bot.adaptiveStatus() + " · samples="
							+ bot.getAdaptiveAim().sampleCount() + " · lead="
							+ bot.effectiveLeadMs() + "ms · pending="
							+ (bot.isAttemptPending() ? "YES" : "NO");
					case FIXED -> MiningBotFixedAim.effectiveLeadMs(settings.getFixedBreakMs(), settings.getFixedLeadMs()) == 0
							? "FIXED · early switching disabled"
							: String.format(Locale.ROOT, "FIXED · switch=%dms · lead=%dms",
									MiningBotFixedAim.switchAfterMs(settings.getFixedBreakMs(), settings.getFixedLeadMs()),
									MiningBotFixedAim.effectiveLeadMs(settings.getFixedBreakMs(), settings.getFixedLeadMs()));
					case TICK -> {
						BreakTickMeter<?> meter = bot.getBreakMeter();
						int measured = meter.measuredBreakTicks();
						yield String.format(Locale.ROOT, "TICK · hold %d+%d = %dms · measured %s",
								settings.getBreakTicks(), settings.getTickMargin(),
								MiningBotTickAim.switchAfterMs(settings.getBreakTicks(), settings.getTickMargin(),
										MiningBotController.tickTimingTps()),
								measured > 0 ? measured + " (" + meter.cleanSamples() + ")" : "-");
					}
				}));
	}

	void buildRouteWalker(Minecraft mc, List<Setting> s) {
		var walker = ctx.routeWalkerController;
		RouteWalkerSettings settings = walker.getSettings();
		s.add(new PageActionSetting("Route Walker", "Walk and mine a saved loop",
				GuiPaint.Icon.ROUTE, walker::isActive,
				() -> walker.isActive() ? "ON · node " + walker.currentTarget1Based()
						: GuiPageContext.stopped(walker.getStopReason()),
				() -> ctx.keyName("key.dragsimmacro.mining_toggle"),
				() -> { ctx.prepareMacroStart(); walker.start(mc); },
				() -> walker.stop(mc, "GUI_STOP")));

		s.add(ctx.header("Basic settings"));
		s.add(ctx.checkedSlider("Turn Speed", "Linear yaw speed in Auto Turn mode", "route turn speed",
				RouteWalkerSettings.MIN_TURN_SPEED_DPS, RouteWalkerSettings.MAX_TURN_SPEED_DPS, 5,
				settings::getTurnSpeedDps, settings::setTurnSpeedDps,
				v -> String.format(Locale.ROOT, "%.0f deg/s", v)));
		s.add(ctx.dropdown("Movement Mode", "WASD Only keeps looking down without automatic yaw turns",
				new String[]{"Auto Turn", "WASD Only"},
				() -> settings.isWASDMovement() ? "WASD Only" : "Auto Turn",
				v -> ctx.saveResult(settings.setWASDMovement("WASD Only".equals(v)), "route movement mode")));
		s.add(ctx.checkedToggle("Show Route", "Draw nodes and loop lines in the world", "route display",
				settings::isShowRoute, settings::setShowRoute));
		s.add(ctx.checkedToggle("Route Deviation Check",
				"Stop when more than 6 blocks horizontal or 4 blocks vertical from the route; OFF disables left route stop",
				"route deviation check", settings::isDeviationCheck, settings::setDeviationCheck));
		s.add(new ButtonSetting("Turn Speed Default", "Reset only Route Walker turn speed",
				"Reset Speed", () -> ctx.saveResult(settings.resetTurnSpeed(), "route turn speed reset")));

		s.add(ctx.header("Route editor"));
		s.add(ctx.routeEditor());
	}

	void buildZealot(Minecraft mc, List<Setting> s) {
		ZealotController bot = ctx.zealotController;
		ZealotSettings settings = bot.getSettings();
		s.add(new PageActionSetting("Zealot Bot", "Farm Zealots with Ability (FoT) or Death Bow + AOTE teleport",
				GuiPaint.Icon.SWORD, bot::isActive,
				() -> bot.isActive()
						? bot.getState().name() + (bot.isShortbowActive() ? " · Bow" : "")
						: GuiPageContext.stopped(bot.getStopReason()),
				() -> ctx.keyName("key.dragsimmacro.macro_toggle"),
				() -> { ctx.prepareMacroStart(); bot.start(mc); },
				() -> bot.stop(mc, "GUI_STOP")));

		s.add(ctx.header("Targets"));
		s.add(ctx.checkedToggle("Zealot", "Target regular Dragon's Nest Zealots",
				settings::isTargetNormalZealot, settings::setTargetNormalZealot));
		s.add(ctx.checkedToggle("Zealot Bruiser", "Target underground Zealot Bruisers",
				settings::isTargetBruiser, settings::setTargetBruiser));
		s.add(ctx.checkedToggle("Special Zealot", "Prioritize Special Zealots when present",
				settings::isTargetSpecialZealot, settings::setTargetSpecialZealot));
		s.add(ctx.checkedSlider("Scan Range", "Maximum target search distance", "scan range",
				ZealotSettings.MIN_SCAN_RANGE, ZealotSettings.MAX_SCAN_RANGE, 2,
				settings::getScanRange, settings::setScanRange,
				v -> String.format(Locale.ROOT, "%.0fm", v)));

		s.add(ctx.header("Main weapon"));
		s.add(ctx.dropdown("Weapon Mode",
				"Auto detects Death Bow / Shortbow from Weapon Slot; Death Bow fires instant left-click arrows with ballistics",
				new String[]{
						ZealotWeaponMode.AUTO.label(),
						ZealotWeaponMode.ABILITY.label(),
						ZealotWeaponMode.DEATH_BOW.label()
				},
				() -> settings.getWeaponMode().label(),
				v -> {
					ctx.saveResult(settings.setWeaponMode(ZealotWeaponMode.fromLabel(v)), "weapon mode");
					ctx.rebuildActive();
				}));
		s.add(ctx.checkedSlider("Weapon Slot", "Hotbar slot of your main weapon (e.g. Flower of Truth or Death Bow)",
				"weapon slot", ZealotSettings.MIN_SLOT, ZealotSettings.MAX_SLOT, 1,
				() -> (double) settings.getWeaponSlot(),
				v -> settings.setWeaponSlot((int) Math.round(v)),
				v -> String.format(Locale.ROOT, "Slot %.0f", v)));
		if (settings.getWeaponMode() != ZealotWeaponMode.DEATH_BOW) {
			s.add(ctx.checkedSlider("Weapon Range", "Maximum ability cast distance (Flower of Truth ~19m)",
					"weapon range", ZealotSettings.MIN_WEAPON_RANGE, ZealotSettings.MAX_WEAPON_RANGE, 0.5,
					settings::getWeaponRange, settings::setWeaponRange,
					v -> String.format(Locale.ROOT, "%.1fm", v)));
		}
		if (settings.getWeaponMode() != ZealotWeaponMode.ABILITY) {
			s.add(ctx.checkedSlider("Bow Range", "Maximum Death Bow / Shortbow snipe distance (~32m recommended)",
					"bow range", ZealotSettings.MIN_BOW_RANGE, ZealotSettings.MAX_BOW_RANGE, 1.0,
					settings::getBowRange, settings::setBowRange,
					v -> String.format(Locale.ROOT, "%.0fm", v)));
		}
		s.add(ctx.checkedSlider("Cooldown Override",
				"0ms = automatic (Ability lore ~1000ms, Death Bow ~250ms)", "cooldown override",
				ZealotSettings.MIN_COOLDOWN_OVERRIDE_MS, ZealotSettings.MAX_COOLDOWN_OVERRIDE_MS, 50,
				() -> (double) settings.getWeaponCooldownOverrideMs(),
				v -> settings.setWeaponCooldownOverrideMs(Math.round(v)),
				v -> v <= 0.5 ? "Auto" : String.format(Locale.ROOT, "%.0fms", v)));
		s.add(ctx.checkedSlider("Cluster Radius", "Neighbor distance counted for bounce multi-kills",
				"cluster radius", ZealotSettings.MIN_CLUSTER_RADIUS, ZealotSettings.MAX_CLUSTER_RADIUS, 0.5,
				settings::getClusterRadius, settings::setClusterRadius,
				v -> String.format(Locale.ROOT, "%.1fm", v)));
		s.add(ctx.checkedSlider("Aim Tolerance", "Allowed angular error (Death Bow also scales tightly with distance)",
				"aim tolerance", ZealotSettings.MIN_AIM_TOLERANCE_DEG, ZealotSettings.MAX_AIM_TOLERANCE_DEG, 0.5,
				settings::getAimToleranceDeg, settings::setAimToleranceDeg,
				v -> String.format(Locale.ROOT, "%.1f°", v)));
		if (settings.getWeaponMode() != ZealotWeaponMode.DEATH_BOW) {
			s.add(ctx.checkedToggle("Melee Weave",
					"Mix left-click melee hits into nearby Zealots/Bruisers during right-click cooldown",
					settings::isMeleeWeave, settings::setMeleeWeave));
		}

		s.add(ctx.header("Teleport sword"));
		s.add(ctx.checkedToggleRebuild("Auto Warp",
				"Switch to Warp Slot and right-click when the next target or waypoint is far",
				settings::isAutoWarp, settings::setAutoWarp));
		if (settings.isAutoWarp()) {
			s.add(ctx.checkedSlider("Warp Slot", "Hotbar slot of the teleport sword (e.g. Aspect of the End)",
					"warp slot", ZealotSettings.MIN_SLOT, ZealotSettings.MAX_SLOT, 1,
					() -> (double) settings.getWarpSlot(),
					v -> settings.setWarpSlot((int) Math.round(v)),
					v -> String.format(Locale.ROOT, "Slot %.0f", v)));
			s.add(ctx.checkedSlider("Warp Distance", "Minimum distance to target before warping",
					"warp distance", ZealotSettings.MIN_WARP_DISTANCE, ZealotSettings.MAX_WARP_DISTANCE, 1,
					settings::getWarpMinDistance, settings::setWarpMinDistance,
					v -> String.format(Locale.ROOT, "%.0fm", v)));
			s.add(ctx.checkedSlider("Max Chained Warps", "Maximum teleports per burst",
					"max chained warps", ZealotSettings.MIN_WARP_CHAIN, ZealotSettings.MAX_WARP_CHAIN, 1,
					() -> (double) settings.getWarpMaxChained(),
					v -> settings.setWarpMaxChained((int) Math.round(v)),
					v -> String.format(Locale.ROOT, "%.0f×", v)));
			s.add(ctx.checkedSlider("Min Mana Reserve", "Skip warping when live mana is below this reserve",
					"min mana reserve", ZealotSettings.MIN_MANA_RESERVE, ZealotSettings.MAX_MANA_RESERVE, 25,
					() -> (double) settings.getMinManaForWarp(),
					v -> settings.setMinManaForWarp((int) Math.round(v)),
					v -> String.format(Locale.ROOT, "%.0f mana", v)));
		}

		s.add(ctx.header("Movement & aim"));
		s.add(ctx.checkedToggle("Auto Roam", "Patrol the Dragon's Nest ring automatically when no Zealots are in sight",
				settings::isRoamWhenEmpty, settings::setRoamWhenEmpty));
		s.add(ctx.checkedToggle("Path Visualizer",
				"Show the live 3D A* path ribbon, jump markers and warp corridor arc in-world",
				settings::isShowPathVisualizer, settings::setShowPathVisualizer));
		s.add(ctx.checkedSlider("Turn Speed", "Reference turn speed (large flicks accelerate naturally)", "turn speed",
				ZealotSettings.MIN_TURN_SPEED_DPS, ZealotSettings.MAX_TURN_SPEED_DPS, 10,
				settings::getTurnSpeedDps, settings::setTurnSpeedDps,
				v -> String.format(Locale.ROOT, "%.0f deg/s", v)));
		s.add(ctx.checkedToggle("Mouse Steps", "Round view movement to whole mouse sensitivity counts",
				settings::isMouseSteps, settings::setMouseSteps));

		s.add(ctx.header("Auto Clicker"));
		s.add(ctx.configToggleRebuild("Auto Clicker",
				"While ON, holding left click keeps clicking at a random rate between Min and Max CPS. Paused while a macro runs",
				c -> c.autoClickerEnabled, (c, v) -> c.autoClickerEnabled = v));
		if (MacroConfig.get().autoClickerEnabled) {
			s.add(new SliderSetting("Min CPS", "Slowest click rate", 1, 20, 0.5,
					() -> MacroConfig.get().getAutoClickerMinCps(),
					v -> MacroConfig.get().setAutoClickerMinCps(v),
					v -> String.format(Locale.ROOT, "%.1f CPS", v)));
			s.add(new SliderSetting("Max CPS", "Fastest click rate", 1, 20, 0.5,
					() -> MacroConfig.get().getAutoClickerMaxCps(),
					v -> MacroConfig.get().setAutoClickerMaxCps(v),
					v -> String.format(Locale.ROOT, "%.1f CPS", v)));
			s.add(ctx.configToggle("Break Blocks",
					"Stop clicking while the crosshair is on a block, so holding still mines it",
					c -> c.autoClickerBreakBlocks, (c, v) -> c.autoClickerBreakBlocks = v));
		}

		s.add(ctx.header("Bonemerang"));
		s.add(new InfoSetting("Throw Key",
				"One press throws every Bonemerang in the hotbar, left to right. Change it in Minecraft Controls",
				() -> ctx.keyName("key.dragsimmacro.bonemerang_throw")));
		s.add(new SliderSetting("Return Slot", "Hotbar slot selected after the last throw", 1, 9, 1,
				() -> MacroConfig.get().getBonemerangReturnSlot(),
				v -> MacroConfig.get().setBonemerangReturnSlot(v),
				v -> String.format(Locale.ROOT, "Slot %.0f", v)));
		s.add(new SliderSetting("Throw Interval",
				"Ticks between throws. 1 = one per tick, the fastest; raise it if throws get dropped", 1, 10, 1,
				() -> MacroConfig.get().getBonemerangThrowIntervalTicks(),
				v -> MacroConfig.get().setBonemerangThrowIntervalTicks(v),
				v -> String.format(Locale.ROOT, "%.0f tick%s (%.0f ms)", v, v == 1 ? "" : "s", v * 50)));
	}
}
