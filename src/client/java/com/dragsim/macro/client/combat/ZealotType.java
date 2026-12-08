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

	public record ParsedName(ZealotType type, int currentHp, int maxHp) {
		public boolean hasHp() {
			return currentHp >= 0 && maxHp > 0;
		}
	}

	private static final Pattern NAME_PATTERN = Pattern.compile(
			"^\\[Lv(\\d+)\\]\\s+(.+?)\\s+([\\d.,]+[kKmM]?)\\s*/\\s*([\\d.,]+[kKmM]?).*$");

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
		ParsedName parsed = parseDetails(rawName);
		return parsed != null ? parsed.type() : null;
	}

	/** Parses both {@link ZealotType} and live HP ({@code cur/max}, or {@code -1} if absent). */
	public static ParsedName parseDetails(String rawName) {
		if (rawName == null || rawName.isBlank()) {
			return null;
		}
		String plain = ChatFormat.stripLegacy(rawName).trim();
		Matcher m = NAME_PATTERN.matcher(plain);
		String mobName;
		int curHp = -1;
		int maxHp = -1;
		if (m.matches()) {
			mobName = m.group(2).trim();
			curHp = parseHpToken(m.group(3));
			maxHp = parseHpToken(m.group(4));
		} else {
			mobName = plain;
		}
		ZealotType type = matchMobName(mobName);
		return type != null ? new ParsedName(type, curHp, maxHp) : null;
	}

	private static ZealotType matchMobName(String mobName) {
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

	static int parseHpToken(String token) {
		if (token == null || token.isBlank()) return -1;
		String clean = token.replace(",", "").trim();
		double mult = 1.0;
		char last = clean.charAt(clean.length() - 1);
		if (last == 'k' || last == 'K') {
			mult = 1_000.0;
			clean = clean.substring(0, clean.length() - 1);
		} else if (last == 'm' || last == 'M') {
			mult = 1_000_000.0;
			clean = clean.substring(0, clean.length() - 1);
		}
		try {
			double v = Double.parseDouble(clean) * mult;
			return Double.isFinite(v) && v >= 0.0 ? (int) Math.round(v) : -1;
		} catch (NumberFormatException e) {
			return -1;
		}
	}
}
