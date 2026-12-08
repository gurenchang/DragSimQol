package com.dragsim.macro.client.core;

import java.util.Locale;

/** Shared human-readable formatting for Mining Bot and Route Walker stop reason codes. */
public final class StopReasons {
	private StopReasons() {
	}

	public static String display(String reason) {
		if (reason == null || reason.isEmpty()) {
			return "stopped";
		}
		return switch (reason) {
			case "MANUAL_STOP" -> "manual stop";
			case "GUI_OPENED" -> "GUI opened";
			case "GUI_STOP" -> "stopped from GUI";
			case "PLAYER_DIED" -> "player died";
			case "WORLD_LOST" -> "disconnected";
			case "WORLD_CHANGED" -> "world changed";
			case "MOVED" -> "player moved";
			case "TOOL_CHANGED" -> "tool changed";
			case "TOOL_UNSUITABLE" -> "tool not suitable";
			case "EMPTY_HAND" -> "empty hand";
			case "TARGET_CHANGED" -> "target changed";
			case "TELEPORTED" -> "teleported";
			case "DEVIATED" -> "deviated from route";
			case "STUCK" -> "stuck";
			case "WALL_BLOCKED" -> "blocked by wall";
			case "FLOOR_MISSING_TIMEOUT" -> "End Stone did not regenerate";
			case "FELL" -> "fell below route";
			case "CHUNK_UNLOADED" -> "chunk unloaded";
			case "CLIENT_STOPPING" -> "client stopping";
			case "OWNERSHIP_LOST" -> "another macro active";
			case "OUT_OF_FUEL" -> "drill out of fuel";
			case "REFUEL_FAILED" -> "drill refuel failed";
			default -> reason.toLowerCase(Locale.ROOT).replace('_', ' ');
		};
	}
}
