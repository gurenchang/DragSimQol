package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.CommandFeedback;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;

/** Client commands for the Zealot Bot ({@code /zealot}). */
public final class ZealotCommand {
	private ZealotCommand() {
	}

	public static void register(ZealotController bot) {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
				dispatcher.register(ClientCommands.literal("zealot")
						.executes(ctx -> {
							sendStatus(ctx.getSource(), bot);
							return Command.SINGLE_SUCCESS;
						})
						.then(ClientCommands.literal("start").executes(ctx -> {
							bot.start(Minecraft.getInstance());
							return Command.SINGLE_SUCCESS;
						}))
						.then(ClientCommands.literal("stop").executes(ctx -> {
							bot.stop(Minecraft.getInstance(), "MANUAL_STOP");
							return Command.SINGLE_SUCCESS;
						}))
						.then(ClientCommands.literal("status").executes(ctx -> {
							sendStatus(ctx.getSource(), bot);
							return Command.SINGLE_SUCCESS;
						}))
						.then(ClientCommands.literal("mode")
								.then(ClientCommands.literal("auto").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setWeaponMode(ZealotWeaponMode.AUTO),
											"Weapon mode = Auto");
									return Command.SINGLE_SUCCESS;
								}))
								.then(ClientCommands.literal("ability").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setWeaponMode(ZealotWeaponMode.ABILITY),
											"Weapon mode = Ability (FoT)");
									return Command.SINGLE_SUCCESS;
								}))
								.then(ClientCommands.literal("deathbow").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setWeaponMode(ZealotWeaponMode.DEATH_BOW),
											"Weapon mode = Death Bow");
									return Command.SINGLE_SUCCESS;
								})))
						.then(ClientCommands.literal("bowrange")
								.then(ClientCommands.argument("blocks", DoubleArgumentType.doubleArg(
												ZealotSettings.MIN_BOW_RANGE, ZealotSettings.MAX_BOW_RANGE))
										.executes(ctx -> {
											double range = DoubleArgumentType.getDouble(ctx, "blocks");
											saveFeedback(ctx.getSource(), bot.getSettings().setBowRange(range),
													String.format(Locale.ROOT, "Bow range = %.1fm", range));
											return Command.SINGLE_SUCCESS;
										})))
						.then(ClientCommands.literal("slot")
								.then(ClientCommands.argument("slot", IntegerArgumentType.integer(1, 9))
										.executes(ctx -> {
											int slot = IntegerArgumentType.getInteger(ctx, "slot");
											saveFeedback(ctx.getSource(), bot.getSettings().setWeaponSlot(slot),
													"Weapon slot = " + slot);
											return Command.SINGLE_SUCCESS;
										})))
						.then(ClientCommands.literal("warpslot")
								.then(ClientCommands.argument("slot", IntegerArgumentType.integer(1, 9))
										.executes(ctx -> {
											int slot = IntegerArgumentType.getInteger(ctx, "slot");
											saveFeedback(ctx.getSource(), bot.getSettings().setWarpSlot(slot),
													"Warp slot = " + slot);
											return Command.SINGLE_SUCCESS;
										})))
						.then(ClientCommands.literal("warp")
								.then(ClientCommands.literal("on").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setAutoWarp(true), "Auto Warp ON");
									return Command.SINGLE_SUCCESS;
								}))
								.then(ClientCommands.literal("off").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setAutoWarp(false), "Auto Warp OFF");
									return Command.SINGLE_SUCCESS;
								})))
						.then(ClientCommands.literal("roam")
								.then(ClientCommands.literal("on").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setRoamWhenEmpty(true), "Auto Roam ON");
									return Command.SINGLE_SUCCESS;
								}))
								.then(ClientCommands.literal("off").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setRoamWhenEmpty(false), "Auto Roam OFF");
									return Command.SINGLE_SUCCESS;
								})))
						.then(ClientCommands.literal("bruiser")
								.then(ClientCommands.literal("on").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setTargetBruiser(true), "Zealot Bruiser ON");
									return Command.SINGLE_SUCCESS;
								}))
								.then(ClientCommands.literal("off").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setTargetBruiser(false), "Zealot Bruiser OFF");
									return Command.SINGLE_SUCCESS;
								})))
						.then(ClientCommands.literal("path")
								.then(ClientCommands.literal("on").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setShowPathVisualizer(true), "Path Visualizer ON");
									return Command.SINGLE_SUCCESS;
								}))
								.then(ClientCommands.literal("off").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setShowPathVisualizer(false), "Path Visualizer OFF");
									return Command.SINGLE_SUCCESS;
								})))
						.then(ClientCommands.literal("melee")
								.then(ClientCommands.literal("on").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setMeleeWeave(true), "Melee Weave ON");
									return Command.SINGLE_SUCCESS;
								}))
								.then(ClientCommands.literal("off").executes(ctx -> {
									saveFeedback(ctx.getSource(), bot.getSettings().setMeleeWeave(false), "Melee Weave OFF");
									return Command.SINGLE_SUCCESS;
								})))
						.then(ClientCommands.literal("range")
								.then(ClientCommands.argument("blocks", DoubleArgumentType.doubleArg(
												ZealotSettings.MIN_SCAN_RANGE, ZealotSettings.MAX_SCAN_RANGE))
										.executes(ctx -> {
											double range = DoubleArgumentType.getDouble(ctx, "blocks");
											saveFeedback(ctx.getSource(), bot.getSettings().setScanRange(range),
													String.format(Locale.ROOT, "Scan range = %.0fm", range));
											return Command.SINGLE_SUCCESS;
										})))
						.then(ClientCommands.literal("speed")
								.then(ClientCommands.argument("dps", DoubleArgumentType.doubleArg(
												ZealotSettings.MIN_TURN_SPEED_DPS, ZealotSettings.MAX_TURN_SPEED_DPS))
										.executes(ctx -> {
											double dps = DoubleArgumentType.getDouble(ctx, "dps");
											saveFeedback(ctx.getSource(), bot.getSettings().setTurnSpeedDps(dps),
													String.format(Locale.ROOT, "Turn speed = %.0f deg/s", dps));
											return Command.SINGLE_SUCCESS;
										})))));
	}

	private static void sendStatus(FabricClientCommandSource source, ZealotController bot) {
		ZealotSettings s = bot.getSettings();
		ZealotStats st = bot.getStats();
		String activeMode = bot.isShortbowActive() ? "Death Bow" : "Ability";
		CommandFeedback.send(source, String.format(Locale.ROOT,
				"[DragSim] Zealot Bot %s — state=%s mode=%s(%s) slot=%d warp=%s(slot %d) range=%.0fm kills=%d eyes=%d",
				bot.isActive() ? "ON" : "OFF", bot.getState(), activeMode, s.getWeaponMode().label(),
				s.getWeaponSlot(), s.isAutoWarp() ? "ON" : "OFF", s.getWarpSlot(),
				bot.activeWeaponRange(), st.kills(), st.eyes()));
	}

	private static void saveFeedback(FabricClientCommandSource source, boolean saved, String okMessage) {
		CommandFeedback.send(source, saved
				? "[DragSim] Zealot Bot — " + okMessage
				: "[DragSim] Zealot Bot setting save failed");
	}
}
