package com.dragsim.macro.client;

import com.dragsim.macro.client.combat.AutoClicker;
import com.dragsim.macro.client.combat.BonemerangThrow;
import com.dragsim.macro.client.combat.ZealotController;
import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.ServerTickClock;
import com.dragsim.macro.client.core.StopInertia;
import com.dragsim.macro.client.gui.DragsimMacroScreen;
import com.dragsim.macro.client.mining.MiningBotController;
import com.dragsim.macro.client.mining.RefuelTrace;
import com.dragsim.macro.client.render.DragonSpawnTimer;
import com.dragsim.macro.client.route.RouteWalkerController;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;

/**
 * Server disconnect / join lifecycle safety.
 * Stops every active automation, releases MOD-owned inputs, and resets world-bound clocks/timers.
 */
public final class LifecycleSafety {
	private LifecycleSafety() {
	}

	public static void register(ZealotController zealotBot, AutoClicker autoClicker,
			BonemerangThrow bonemerangThrow, RouteWalkerController routeWalker,
			MiningBotController miningBot) {
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) ->
				onConnectionTransition(mc, "DISCONNECT", zealotBot, autoClicker,
						bonemerangThrow, routeWalker, miningBot));

		ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) ->
				onConnectionTransition(mc, "JOIN", zealotBot, autoClicker,
						bonemerangThrow, routeWalker, miningBot));
	}

	private static void onConnectionTransition(Minecraft mc, String reason,
			ZealotController zealotBot, AutoClicker autoClicker,
			BonemerangThrow bonemerangThrow, RouteWalkerController routeWalker,
			MiningBotController miningBot) {
		MacroLogger.get().log("LIFECYCLE " + reason);

		autoClicker.reset();
		bonemerangThrow.cancel();
		if (zealotBot != null) zealotBot.stop(mc, "WORLD_LOST");
		if (routeWalker != null) routeWalker.stop(mc, "WORLD_LOST");
		if (miningBot != null) miningBot.stop(mc, "WORLD_LOST");

		StopInertia.reset();
		ServerTickClock.get().reset();
		DragonSpawnTimer.get().reset();
		RefuelTrace.reset();

		if (mc.screen instanceof DragsimMacroScreen) {
			MacroConfig.save();
			mc.setScreen(null);
		}
	}
}
