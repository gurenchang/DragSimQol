package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.ChatFormat;
import java.util.Locale;

/** Session telemetry for the Zealot Bot (kills, Summoning Eyes, casts, warps, live mana). */
public final class ZealotStats {
	private static final long RATE_WARMUP_MS = 10_000L;

	private long startedAt = -1L;
	private long stoppedAt = -1L;
	private int kills;
	private int eyes;
	private int casts;
	private int warps;
	private int manaCurrent = -1;
	private int manaMax = -1;

	public void start(long nowMs) {
		startedAt = nowMs;
		stoppedAt = -1L;
		kills = 0;
		eyes = 0;
		casts = 0;
		warps = 0;
	}

	public void stop(long nowMs) {
		if (startedAt >= 0 && stoppedAt < 0) {
			stoppedAt = nowMs;
		}
	}

	public void recordKill() { kills++; }
	public void recordEye() { eyes++; }
	public void recordCast() { casts++; }
	public void recordWarp() { warps++; }

	public void updateMana(int current, int max) {
		manaCurrent = current;
		manaMax = max;
	}

	/** Inspects a server game chat message for Summoning Eye drops. */
	public boolean onChatMessage(String raw) {
		if (raw == null || raw.isEmpty()) return false;
		String plain = ChatFormat.stripLegacy(raw);
		if (plain.contains("RARE DROP!") && plain.contains("Summoning Eye")) {
			eyes++;
			return true;
		}
		return false;
	}

	public boolean hasSession() { return startedAt >= 0; }
	public long stoppedAt() { return stoppedAt; }
	public int kills() { return kills; }
	public int eyes() { return eyes; }
	public int casts() { return casts; }
	public int warps() { return warps; }
	public int manaCurrent() { return manaCurrent; }
	public int manaMax() { return manaMax; }
	public boolean hasMana() { return manaCurrent >= 0 && manaMax > 0; }

	public long elapsedMs(long nowMs) {
		if (startedAt < 0) return 0L;
		long end = stoppedAt >= 0 ? stoppedAt : nowMs;
		return Math.max(0L, end - startedAt);
	}

	/** Kills per minute, or -1 during the initial warm-up window. */
	public double killsPerMinute(long nowMs) {
		long ms = elapsedMs(nowMs);
		if (ms < RATE_WARMUP_MS) return -1.0;
		return kills * 60_000.0 / ms;
	}

	public static String duration(long ms) {
		long sec = Math.max(0L, ms / 1000L);
		long h = sec / 3600L;
		long m = (sec % 3600L) / 60L;
		long s = sec % 60L;
		return h > 0
				? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
				: String.format(Locale.ROOT, "%d:%02d", m, s);
	}
}
