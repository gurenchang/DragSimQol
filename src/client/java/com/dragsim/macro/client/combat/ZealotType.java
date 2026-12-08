package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.ChatFormat;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Zealot entity variants on DragSim (verified from 26.1.2 replays).
 * Mob custom names sit directly on the {@code minecraft:enderman} entity in the format
 * {@code [Lv55] Zealot 13,000/13,000} or {@code [Lv100] Zealot Bruiser 65,000/65,000}.
 */
public enum ZealotType {
	NORMAL("Zealot"),
	BRUISER("Zealot Bruiser"),
	SPECIAL("Special Zealot");

	private static final Pattern NAME_PATTERN = Pattern.compile(
			"^\\[Lv(\\d+)\\]\\s+(.+?)\\s+[\\d.,]+[kKmM]?\\s*/\\s*[\\d.,]+[kKmM]?.*$");

	private final String displayName;

	ZealotType(String displayName) {
		this.displayName = displayName;
	}

	public String displayName() {
		return displayName;
	}

	/**
	 * Parses a DragSim mob display/custom name into a {@link ZealotType}, or {@code null}
	 * for non-Zealot entities (ordinary Enderman, Voidling, Watcher, Obsidian Defender, etc.).
	 */
	public static ZealotType parse(String rawName) {
		if (rawName == null || rawName.isBlank()) {
			return null;
		}
		String plain = ChatFormat.stripLegacy(rawName).trim();
		Matcher m = NAME_PATTERN.matcher(plain);
		String mobName = m.matches() ? m.group(2).trim() : plain;
		String lower = mobName.toLowerCase(Locale.ROOT);
		if ("zealot".equals(lower)) {
			return NORMAL;
		}
		if ("zealot bruiser".equals(lower)) {
			return BRUISER;
		}
		if ("special zealot".equals(lower)) {
			return SPECIAL;
		}
		return null;
	}
}
