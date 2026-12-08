package com.dragsim.macro.client;

import com.dragsim.macro.DragsimMacroMod;
import com.dragsim.macro.client.alert.AlertMonitor;
import com.dragsim.macro.client.alert.SpawnLogCommand;
import com.dragsim.macro.client.combat.AutoClicker;
import com.dragsim.macro.client.combat.BonemerangThrow;
import com.dragsim.macro.client.combat.ItemInspectCommand;
import com.dragsim.macro.client.combat.ZealotCommand;
import com.dragsim.macro.client.combat.ZealotController;
import com.dragsim.macro.client.combat.ZealotHud;
import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.ServerTickClock;
import com.dragsim.macro.client.core.StealthMode;
import com.dragsim.macro.client.core.StopInertia;
import com.dragsim.macro.client.gui.DragsimMacroScreen;
import com.dragsim.macro.client.gui.GuiTheme;
import com.dragsim.macro.client.mining.MiningBotCommand;
import com.dragsim.macro.client.mining.MiningBotController;
import com.dragsim.macro.client.mining.MiningBotHud;
import com.dragsim.macro.client.render.AlertFlash;
import com.dragsim.macro.client.render.ChinaHatLayer;
import com.dragsim.macro.client.render.DragonSpawnOverlay;
import com.dragsim.macro.client.render.DragonSpawnTimer;
import com.dragsim.macro.client.render.MiningSpotWaypointOverlay;
import com.dragsim.macro.client.render.TargetBlockHighlight;
import com.dragsim.macro.client.render.ToastOverlay;
import com.dragsim.macro.client.render.ZealotEspOverlay;
import com.dragsim.macro.client.render.ZealotPathOverlay;
import com.dragsim.macro.client.route.RouteOverlay;
import com.dragsim.macro.client.route.RouteWalkerCommand;
import com.dragsim.macro.client.route.RouteWalkerController;
import com.mojang.brigadier.Command;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

public class DragsimMacroClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		MacroLogger.get().startup();

		ZealotController zealotBot = new ZealotController();
		RouteWalkerController routeWalker = new RouteWalkerController();
		MiningBotController miningBot = new MiningBotController();
		AlertMonitor alertMonitor = new AlertMonitor(
				() -> miningBot.isActive() || routeWalker.isActive() || zealotBot.isActive(),
				() -> miningBot.isActive() || routeWalker.isActive());

		ClientKeybinds keys = ClientKeybinds.registerAll();
		AutoClicker autoClicker = new AutoClicker();
		BonemerangThrow bonemerangThrow = new BonemerangThrow(keys.bonemerang);

		GuiTheme.apply(GuiTheme.Accent.fromName(MacroConfig.get().themeAccent));

		registerCommands(zealotBot, routeWalker, miningBot);
		registerMessageAndEntityEvents(zealotBot, miningBot, alertMonitor);
		registerLifecycleAndScreenEvents(zealotBot, routeWalker, miningBot);
		registerTickEvents(keys, zealotBot, autoClicker, bonemerangThrow, routeWalker, miningBot, alertMonitor);
		registerOverlays(zealotBot, routeWalker, miningBot);

		LifecycleSafety.register(zealotBot, autoClicker, bonemerangThrow, routeWalker, miningBot);
		DragsimMacroMod.LOGGER.info("DragSimQol client initialized");
	}

	private static void registerCommands(ZealotController zealotBot,
			RouteWalkerController routeWalker, MiningBotController miningBot) {
		ZealotCommand.register(zealotBot);
		RouteWalkerCommand.register(routeWalker);
		MiningBotCommand.register(miningBot);
		ItemInspectCommand.register();
		SpawnLogCommand.register();

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
				dispatcher.register(ClientCommands.literal("zealotgui").executes(ctx -> {
					openGui(Minecraft.getInstance(), zealotBot, routeWalker, miningBot);
					return Command.SINGLE_SUCCESS;
				})));
	}

	private static void registerMessageAndEntityEvents(ZealotController zealotBot,
			MiningBotController miningBot, AlertMonitor alertMonitor) {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			String text = message.getString();
			Minecraft mc = Minecraft.getInstance();
			miningBot.onServerMessage(text);
			zealotBot.onGameMessage(text, overlay);
			if (!overlay) {
				alertMonitor.onMessage(mc, text);
				DragonSpawnTimer.get().onGameMessage(mc, text);
			}
			alertMonitor.onStaffCheckText(mc, overlay ? "action bar" : "chat", text);
		});
		ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, timestamp) ->
				alertMonitor.onMessage(Minecraft.getInstance(), message.getString()));
		ClientEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			Minecraft mc = Minecraft.getInstance();
			alertMonitor.onEntityLoad(mc, entity);
			DragonSpawnTimer.get().onEntityLoad(entity);
			SpawnLogCommand.onEntityLoad(mc, entity);
		});
	}

	private static void registerLifecycleAndScreenEvents(ZealotController zealotBot,
			RouteWalkerController routeWalker, MiningBotController miningBot) {
		ScreenEvents.BEFORE_INIT.register((mc, screen, width, height) -> {
			zealotBot.stop(mc, "GUI_OPENED");
			routeWalker.stop(mc, "GUI_OPENED");
			miningBot.stop(mc, "GUI_OPENED");
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
			zealotBot.stop(mc, "CLIENT_STOPPING");
			routeWalker.stop(mc, "CLIENT_STOPPING");
			miningBot.stop(mc, "CLIENT_STOPPING");
		});
	}

	private static void registerTickEvents(ClientKeybinds keys, ZealotController zealotBot,
			AutoClicker autoClicker, BonemerangThrow bonemerangThrow,
			RouteWalkerController routeWalker, MiningBotController miningBot, AlertMonitor alertMonitor) {
		// START_CLIENT_TICK: runs before vanilla's handleKeybinds consumes hotbar/use/attack clicks.
		ClientTickEvents.START_CLIENT_TICK.register(mc -> {
			boolean focusedNoScreen = mc.screen == null && mc.isWindowActive();
			if (ClientKeybinds.consumePressed(keys.zealotToggle) && focusedNoScreen) {
				zealotBot.toggle(mc);
			}
			if (ClientKeybinds.consumePressed(keys.miningToggle) && focusedNoScreen) {
				routeWalker.toggle(mc);
			}
			if (ClientKeybinds.consumePressed(keys.miningBotToggle) && focusedNoScreen) {
				miningBot.toggle(mc);
			}
			zealotBot.tickStart(mc);
			autoClicker.tickStart(mc);
			bonemerangThrow.tickStart(mc);
		});

		// END_CLIENT_TICK: alerts/clocks → hotkeys → active automation → stop inertia.
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			alertMonitor.tick(mc);
			SpawnLogCommand.tick(mc);
			String clockChange = ServerTickClock.get().stateChange(MacroClock.nowMs());
			if (clockChange != null) {
				for (String line : clockChange.split("\n")) {
					MacroLogger.get().log(line);
				}
			}
			DragonSpawnTimer.get().tick(mc);

			if (ClientKeybinds.consumePressed(keys.stealth)) StealthMode.toggle(mc);
			if (ClientKeybinds.consumePressed(keys.gui)) {
				openGui(mc, zealotBot, routeWalker, miningBot);
			}

			if (miningBot.isActive()) {
				miningBot.tickEnd(mc);
			} else if (routeWalker.isActive()) {
				routeWalker.tickEnd(mc);
			} else {
				zealotBot.tickEnd(mc);
			}

			StopInertia.tick(mc);
		});
	}

	private static void registerOverlays(ZealotController zealotBot,
			RouteWalkerController routeWalker, MiningBotController miningBot) {
		ZealotEspOverlay zealotEsp = new ZealotEspOverlay(zealotBot);
		ZealotPathOverlay zealotPath = new ZealotPathOverlay(zealotBot);
		HudElementRegistry.addLast(DragsimMacroMod.id("zealotdebug_esp_normal"),
				StealthMode.hide(zealotEsp));
		HudElementRegistry.addLast(DragsimMacroMod.id("zealot_hud"),
				StealthMode.hide(new ZealotHud(zealotBot)));
		// Drawn below chat so chat input and autocomplete are never obscured.
		HudElementRegistry.addFirst(DragsimMacroMod.id("mining_route"),
				StealthMode.hide(new RouteOverlay(routeWalker)));
		HudElementRegistry.addLast(DragsimMacroMod.id("mining_bot_hud"),
				StealthMode.hide(new MiningBotHud(miningBot)));
		HudElementRegistry.addLast(DragsimMacroMod.id("toasts"), StealthMode.hide(new ToastOverlay()));
		HudElementRegistry.addLast(DragsimMacroMod.id("alert_flash"), StealthMode.hide(new AlertFlash()));

		TargetBlockHighlight targetHighlight = new TargetBlockHighlight(
				() -> activeTargetBlock(miningBot, routeWalker),
				miningBot::breakProgress,
				miningBot::getLastMinedPos);
		LevelRenderEvents.BEFORE_GIZMOS.register(ctx -> {
			if (StealthMode.on()) {
				targetHighlight.reset();
				return;
			}
			targetHighlight.render(ctx);
			zealotPath.renderWorld(ctx);
			zealotEsp.renderWorld(ctx);
		});

		// Dragon summon countdown and mining spot waypoints intentionally remain visible in recording mode.
		DragonSpawnOverlay dragonSpawn = new DragonSpawnOverlay();
		HudElementRegistry.addLast(DragsimMacroMod.id("dragon_spawn"), dragonSpawn);
		LevelRenderEvents.BEFORE_GIZMOS.register(dragonSpawn::renderWorld);

		MiningSpotWaypointOverlay spotWaypoints = new MiningSpotWaypointOverlay();
		HudElementRegistry.addLast(DragsimMacroMod.id("mining_spot_waypoints"), spotWaypoints);
		LevelRenderEvents.BEFORE_GIZMOS.register(spotWaypoints::renderWorld);

		LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
			if (renderer instanceof AvatarRenderer<?> avatar) {
				helper.register(new ChinaHatLayer(avatar));
			}
		});
	}

	private static BlockPos activeTargetBlock(MiningBotController miningBot, RouteWalkerController routeWalker) {
		if (miningBot.isActive()) {
			return miningBot.getTargetPos();
		}
		Minecraft mc = Minecraft.getInstance();
		if (routeWalker.isActive() && mc.level != null
				&& mc.hitResult instanceof BlockHitResult hit
				&& hit.getType() == HitResult.Type.BLOCK
				&& mc.level.getBlockState(hit.getBlockPos()).is(Blocks.END_STONE)) {
			return hit.getBlockPos();
		}
		return null;
	}

	private static void openGui(Minecraft mc, ZealotController zealotBot,
			RouteWalkerController routeWalker, MiningBotController miningBot) {
		zealotBot.stop(mc, "GUI_OPENED");
		routeWalker.stop(mc, "GUI_OPENED");
		miningBot.stop(mc, "GUI_OPENED");
		mc.setScreen(new DragsimMacroScreen(zealotBot, routeWalker, miningBot));
	}
}
