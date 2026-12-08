package com.dragsim.macro.client.alert;

import com.dragsim.macro.client.core.ChatFormat;
import com.dragsim.macro.client.core.CommandFeedback;
import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.StealthMode;
import com.mojang.brigadier.Command;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;

/**
 * /spawnlog: while on, every entity that spawns within RADIUS blocks (horizontal) is printed to chat and the log,
 * macro or not. For finding out what a server effect (e.g. Giant's Sword) is made of, to tune New Entity Check.
 */
public final class SpawnLogCommand {
	private static final double RADIUS = 32.0;
	private static final EntitySpawnBuffer SPAWN_BUFFER = new EntitySpawnBuffer();
	private static boolean enabled;

	private SpawnLogCommand() {
	}

	public static void register() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
				dispatcher.register(ClientCommands.literal("spawnlog").executes(ctx -> {
					enabled = !enabled;
					SPAWN_BUFFER.clear();
					CommandFeedback.send(ctx.getSource(), enabled
							? String.format(Locale.ROOT, "Spawn log ON — entities spawning within %.0f blocks go to chat", RADIUS)
							: "Spawn log OFF");
					return Command.SINGLE_SUCCESS;
				})));
	}

	/** Main thread, Fabric ENTITY_LOAD. */
	public static void onEntityLoad(Minecraft mc, Entity entity) {
		if (!enabled || mc == null || mc.player == null || entity == mc.player) return;
		SPAWN_BUFFER.enqueueIfWithin(mc.player, entity, RADIUS);
	}

	/** END_CLIENT_TICK. */
	public static void tick(Minecraft mc) {
		if (mc == null || mc.player == null) {
			SPAWN_BUFFER.clear();
			return;
		}
		List<EntitySpawnBuffer.Entry> due = SPAWN_BUFFER.tickAndDrain();
		if (due.isEmpty()) return;
		for (EntitySpawnBuffer.Entry p : due) {
			String line = String.format(Locale.ROOT, "%s %s %.1fm dy=%+.1f", EntityType.getKey(p.entity().getType()),
					AlertMonitor.entityDetail(p.entity()), p.distance(), p.dy());
			MacroLogger.get().log(String.format(Locale.ROOT, "SPAWN_LOG %s at (%.1f, %.1f, %.1f)",
					line, p.spawnPos().x, p.spawnPos().y, p.spawnPos().z));
			if (!StealthMode.on()) mc.gui.getChat().addClientSystemMessage(ChatFormat.format("Spawn: " + line));
		}
	}
}
