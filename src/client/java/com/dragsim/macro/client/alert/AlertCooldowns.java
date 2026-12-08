package com.dragsim.macro.client.alert;

import java.util.Arrays;

/**
 * Per-alert-kind cooldown tracker for {@link AlertMonitor}.
 * Repeats inside a cooldown window do not extend the window.
 */
final class AlertCooldowns {
	enum Kind {
		CHAT(3_000),
		INSTANCE_CHAT(3_000),
		SERVER_MOVE(3_000),
		HELD_SLOT(3_000),
		HELD_ITEM(3_000),
		KNOCKBACK(3_000),
		/** One staff check shows up in chat, title and its terminal GUI; alert once. */
		STAFF_CHECK(30_000),
		NEW_ENTITY(10_000),
		ITEM_DROP(10_000),
		BLOCK_CHANGE(3_000),
		/** One check streams particles for seconds; alert once. */
		PARTICLE(10_000),
		SOUND(10_000),
		EFFECT(3_000),
		DAMAGE(3_000);

		final long cooldownMs;

		Kind(long cooldownMs) {
			this.cooldownMs = cooldownMs;
		}
	}

	private final long[] lastAt = new long[Kind.values().length];

	AlertCooldowns() {
		reset();
	}

	/** True if {@code kind} fired less than its cooldown ago. */
	boolean inCooldown(Kind kind, long nowMs) {
		long last = lastAt[kind.ordinal()];
		return last != Long.MIN_VALUE && nowMs - last < kind.cooldownMs;
	}

	/**
	 * Attempts to start a new alert for {@code kind}. Returns {@code true} and records {@code nowMs}
	 * when outside cooldown, or {@code false} (leaving the existing timestamp intact) on a repeat.
	 */
	boolean tryAcquire(Kind kind, long nowMs) {
		if (inCooldown(kind, nowMs)) return false;
		lastAt[kind.ordinal()] = nowMs;
		return true;
	}

	void reset() {
		Arrays.fill(lastAt, Long.MIN_VALUE);
	}

	void reset(Kind kind) {
		lastAt[kind.ordinal()] = Long.MIN_VALUE;
	}
}
