package com.dragsim.macro.client.mining;

import com.dragsim.macro.client.core.CommandFeedback;
import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.ServerTickClock;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;

public final class MiningBotCommand {
	private static final String SAVE_FAILED = "[DragSim] Mining Bot setting save failed";

	private MiningBotCommand() {
	}

	public static void register(MiningBotController bot) {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> {
			var root = ClientCommands.literal("miningbot")
					.then(ClientCommands.literal("start").executes(ctx -> {
						bot.start(Minecraft.getInstance());
						return Command.SINGLE_SUCCESS;
					}))
					.then(ClientCommands.literal("stop").executes(ctx -> {
						bot.stop(Minecraft.getInstance(), "MANUAL_STOP");
						return Command.SINGLE_SUCCESS;
					}))
					.then(ClientCommands.literal("status").executes(ctx -> executeStatus(ctx.getSource(), bot)))
					.then(tickCommand(bot))
					.then(targetCommand(bot))
					.then(rotationCommand(bot))
					.then(driftCommand(bot))
					.then(adaptiveCommand(bot))
					.then(timeoutCommand(bot));
			var miningBotRoot = dispatcher.register(root);
			dispatcher.register(ClientCommands.literal("obsidian").redirect(miningBotRoot));
		});
	}

	private static int executeStatus(FabricClientCommandSource source, MiningBotController bot) {
		String target = bot.getTargetPos() == null ? "-" : bot.getTargetPos().toShortString();
		MiningBotSettings settings = bot.getSettings();
		feedback(source, String.format(Locale.ROOT,
				"[DragSim] Mining Bot %s — targetBlock=%s targetState=%s targetPos=%s candidates=%d waiting=%d turnSpeed=%.0f deg/s aimDrift=%s driftAmount=%.3f aimLead=%s samples=%d observed=%dms lead=%dms pending=%s timeout=%s/%ds lastStop=%s",
				bot.getState(), bot.getSelectedTarget().configValue(),
				bot.getSelectedTarget().stateDescription(), target,
				bot.getCandidateCount(), bot.getWaitingCount(),
				settings.getTurnSpeedDps(),
				settings.isAimDriftEnabled() ? "ON" : "OFF",
				settings.getDriftAmount(), bot.adaptiveStatus(), bot.getAdaptiveAim().sampleCount(),
				bot.getAdaptiveAim().observedMedianMs(), bot.effectiveLeadMs(), bot.isAttemptPending() ? "YES" : "NO",
				settings.isMiningTimeoutEnabled() ? "ON" : "OFF", settings.getTimeoutDurationMs() / 1000, bot.getStopReason()));
		BreakTickMeter<?> meter = bot.getBreakMeter();
		int ping = MiningBotController.pingMs(Minecraft.getInstance());
		ServerTickClock clock = ServerTickClock.get();
		long now = MacroClock.nowMs();
		double serverTicks = meter.serverTicks(ping, clock.tps());
		feedback(source, String.format(Locale.ROOT,
				"[DragSim] Break timing — samples=%d ticks=%d min=%d max=%d observed=%dms crackSamples=%d restarted=%d crackPhase=%sms serverClockTicks=%s serverTicks=%s source=%s ping=%dms latency=%sms unmatchedCracks=%d",
				meter.sampleCount(), meter.medianTicks(), meter.minTicks(), meter.maxTicks(), meter.medianMs(),
				meter.crackSamples(), meter.restartedSamples(), fmt(meter.medianCrackPhaseMs()),
				fmt(meter.medianServerClockTicks()), fmt(serverTicks), meter.source(ping), ping,
				fmt(meter.latencyMs(ping)), bot.getUnmatchedCracks()));
		feedback(source, String.format(Locale.ROOT,
				"[DragSim] Server ticks — tps=%s now=%s sinceSync=%dms stalled=%s pings=%.1f/s pingMode=%s totalPings=%d",
				fmt(clock.tps()), fmt(clock.lastIntervalTps()), clock.msSinceSync(now),
				clock.stalled(now) ? "YES" : "NO", clock.pingsPerSecond(now), clock.pingMode(), clock.totalPings()));
		if (settings.getAimLeadMode() == MiningBotSettings.AimLeadMode.TICK) {
			MiningBotStats stats = bot.getStats();
			feedback(source, String.format(Locale.ROOT,
					"[DragSim] Tick timing — hold=%d+%d switchAfter=%dms measured=%d cleanSamples=%d switches=%d missed=%d",
					settings.getBreakTicks(), settings.getTickMargin(),
					MiningBotTickAim.switchAfterMs(settings.getBreakTicks(), settings.getTickMargin(),
							MiningBotController.tickTimingTps()),
					meter.measuredBreakTicks(), meter.cleanSamples(), stats.leadSwitches(), stats.leadMissed()));
		}
		if (settings.getAimLeadMode() == MiningBotSettings.AimLeadMode.FIXED) {
			feedback(source, "[DragSim] Fixed timing — expected="
					+ settings.getFixedBreakMs() + "ms requestedLead="
					+ settings.getFixedLeadMs() + "ms switchAfter="
					+ (bot.effectiveLeadMs() > 0 ? MiningBotFixedAim.switchAfterMs(
							settings.getFixedBreakMs(), settings.getFixedLeadMs()) + "ms" : "disabled"));
		}
		return Command.SINGLE_SUCCESS;
	}

	/** /miningbot tick on|off|ticks <n>|margin <n>|measured */
	private static LiteralArgumentBuilder<FabricClientCommandSource> tickCommand(MiningBotController bot) {
		return ClientCommands.literal("tick")
				.then(ClientCommands.literal("on").executes(ctx -> saveFeedback(ctx.getSource(),
						bot.getSettings().setAimLeadMode(MiningBotSettings.AimLeadMode.TICK),
						"[DragSim] Mining Bot tick timing ON")))
				.then(ClientCommands.literal("off").executes(ctx -> saveFeedback(ctx.getSource(),
						bot.getSettings().setAimLeadMode(MiningBotSettings.AimLeadMode.OFF),
						"[DragSim] Mining Bot tick timing OFF")))
				.then(ClientCommands.literal("ticks").then(ClientCommands.argument("value",
						IntegerArgumentType.integer(MiningBotSettings.MIN_BREAK_TICKS, MiningBotSettings.MAX_BREAK_TICKS))
						.executes(ctx -> {
							int value = IntegerArgumentType.getInteger(ctx, "value");
							return saveFeedback(ctx.getSource(), bot.getSettings().setBreakTicks(value),
									"[DragSim] Mining Bot break ticks " + value);
						})))
				.then(ClientCommands.literal("margin").then(ClientCommands.argument("value",
						IntegerArgumentType.integer(MiningBotSettings.MIN_TICK_MARGIN, MiningBotSettings.MAX_TICK_MARGIN))
						.executes(ctx -> {
							int value = IntegerArgumentType.getInteger(ctx, "value");
							return saveFeedback(ctx.getSource(), bot.getSettings().setTickMargin(value),
									"[DragSim] Mining Bot tick margin +" + value);
						})))
				.then(ClientCommands.literal("measured").executes(ctx -> {
					int measured = bot.getBreakMeter().measuredBreakTicks();
					if (measured <= 0) {
						feedback(ctx.getSource(), "[DragSim] Mining Bot cannot set break ticks — no tick measurement yet");
						return Command.SINGLE_SUCCESS;
					}
					return saveFeedback(ctx.getSource(), bot.getSettings().setBreakTicks(measured),
							"[DragSim] Mining Bot break ticks " + measured + " — measured from "
									+ bot.getBreakMeter().cleanSamples() + " blocks");
				}));
	}

	private static LiteralArgumentBuilder<FabricClientCommandSource> targetCommand(MiningBotController bot) {
		var target = ClientCommands.literal("target");
		for (MiningBotTarget profile : MiningBotTarget.values()) {
			target.then(ClientCommands.literal(profile.configValue()).executes(ctx -> {
				changeTarget(ctx.getSource(), bot, profile);
				return Command.SINGLE_SUCCESS;
			}));
		}
		return target;
	}

	private static LiteralArgumentBuilder<FabricClientCommandSource> rotationCommand(MiningBotController bot) {
		return ClientCommands.literal("rotation")
				.then(ClientCommands.literal("speed")
						.then(ClientCommands.argument("degreesPerSecond", DoubleArgumentType.doubleArg(
								MiningBotSettings.MIN_TURN_SPEED_DPS, MiningBotSettings.MAX_TURN_SPEED_DPS))
								.executes(ctx -> {
									double value = DoubleArgumentType.getDouble(ctx, "degreesPerSecond");
									return saveFeedback(ctx.getSource(), bot.getSettings().setTurnSpeedDps(value),
											String.format(Locale.ROOT, "[DragSim] Mining Bot turn speed %.0f deg/s", value));
								})))
				.then(ClientCommands.literal("reset").executes(ctx -> saveFeedback(ctx.getSource(),
						bot.getSettings().reset(),
						String.format(Locale.ROOT, "[DragSim] Mining Bot turn speed reset to %.0f deg/s",
								MiningBotSettings.DEFAULT_TURN_SPEED_DPS))));
	}

	private static LiteralArgumentBuilder<FabricClientCommandSource> driftCommand(MiningBotController bot) {
		return ClientCommands.literal("drift")
				.then(ClientCommands.literal("on").executes(ctx -> saveFeedback(ctx.getSource(),
						bot.getSettings().setAimDriftEnabled(true), "[DragSim] Mining Bot aim drift ON")))
				.then(ClientCommands.literal("off").executes(ctx -> saveFeedback(ctx.getSource(),
						bot.getSettings().setAimDriftEnabled(false), "[DragSim] Mining Bot aim drift OFF")))
				.then(ClientCommands.literal("amount")
						.then(ClientCommands.argument("blocks", DoubleArgumentType.doubleArg(
								MiningBotSettings.MIN_DRIFT_AMOUNT, MiningBotSettings.MAX_DRIFT_AMOUNT))
								.executes(ctx -> {
									double value = DoubleArgumentType.getDouble(ctx, "blocks");
									return saveFeedback(ctx.getSource(), bot.getSettings().setDriftAmount(value),
											String.format(Locale.ROOT, "[DragSim] Mining Bot drift amount %.3f blocks", value));
								})));
	}

	private static LiteralArgumentBuilder<FabricClientCommandSource> adaptiveCommand(MiningBotController bot) {
		return ClientCommands.literal("adaptive")
				.then(ClientCommands.literal("on").executes(ctx -> saveFeedback(ctx.getSource(),
						bot.getSettings().setAdaptiveAimLeadEnabled(true), "[DragSim] Mining Bot adaptive aim ON")))
				.then(ClientCommands.literal("off").executes(ctx -> saveFeedback(ctx.getSource(),
						bot.getSettings().setAdaptiveAimLeadEnabled(false), "[DragSim] Mining Bot adaptive aim OFF")))
				.then(ClientCommands.literal("max-lead").then(ClientCommands.argument("milliseconds",
						IntegerArgumentType.integer((int) MiningBotSettings.MIN_LEAD_MS, (int) MiningBotSettings.MAX_LEAD_MS))
						.executes(ctx -> {
							long value = IntegerArgumentType.getInteger(ctx, "milliseconds");
							return saveFeedback(ctx.getSource(), bot.getSettings().setMaxLeadMs(value),
									"[DragSim] Mining Bot max lead " + value + "ms");
						})));
	}

	private static LiteralArgumentBuilder<FabricClientCommandSource> timeoutCommand(MiningBotController bot) {
		int minSec = (int) (MiningBotSettings.MIN_TIMEOUT_MS / 1000L);
		int maxSec = (int) (MiningBotSettings.MAX_TIMEOUT_MS / 1000L);
		return ClientCommands.literal("timeout")
				.then(ClientCommands.literal("on").executes(ctx -> saveFeedback(ctx.getSource(),
						bot.getSettings().setMiningTimeoutEnabled(true), "[DragSim] Mining Bot timeout ON")))
				.then(ClientCommands.literal("off").executes(ctx -> saveFeedback(ctx.getSource(),
						bot.getSettings().setMiningTimeoutEnabled(false), "[DragSim] Mining Bot timeout OFF")))
				.then(ClientCommands.literal("duration").then(ClientCommands.argument("seconds",
						IntegerArgumentType.integer(minSec, maxSec))
						.executes(ctx -> {
							long value = IntegerArgumentType.getInteger(ctx, "seconds") * 1000L;
							return saveFeedback(ctx.getSource(), bot.getSettings().setTimeoutDurationMs(value),
									"[DragSim] Mining Bot timeout duration " + (value / 1000) + "s");
						})));
	}

	private static int saveFeedback(FabricClientCommandSource source, boolean saved, String successMessage) {
		feedback(source, saved ? successMessage : SAVE_FAILED);
		return Command.SINGLE_SUCCESS;
	}

	private static void changeTarget(FabricClientCommandSource source, MiningBotController bot,
			MiningBotTarget target) {
		boolean changed = bot.changeTarget(Minecraft.getInstance(), target);
		feedback(source, changed
				? "[DragSim] Mining Bot target — " + target.stateDescription()
				: "[DragSim] Mining Bot target save failed — selection unchanged");
	}

	private static String fmt(double value) {
		return Double.isNaN(value) ? "-" : String.format(Locale.ROOT, "%.1f", value);
	}

	private static void feedback(FabricClientCommandSource source, String text) {
		CommandFeedback.send(source, text);
		MacroLogger.get().log(text);
	}
}
