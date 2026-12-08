package com.dragsim.macro.client.core;

import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

/** Shared client-command chat reply helper (formatted via {@link ChatFormat}). */
public final class CommandFeedback {
	private CommandFeedback() {
	}

	public static void send(FabricClientCommandSource source, String message) {
		source.sendFeedback(ChatFormat.format(message));
	}
}
