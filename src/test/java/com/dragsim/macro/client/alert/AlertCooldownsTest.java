package com.dragsim.macro.client.alert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AlertCooldownsTest {
	@Test
	void acquiresOncePerWindowWithoutExtendingOnRepeats() {
		AlertCooldowns cooldowns = new AlertCooldowns();
		long window = AlertCooldowns.Kind.CHAT.cooldownMs;

		assertFalse(cooldowns.inCooldown(AlertCooldowns.Kind.CHAT, 1_000));
		assertTrue(cooldowns.tryAcquire(AlertCooldowns.Kind.CHAT, 1_000));
		assertTrue(cooldowns.inCooldown(AlertCooldowns.Kind.CHAT, 1_000 + window - 1));
		// Repeat near the end of the window must fail and must not extend the window.
		assertFalse(cooldowns.tryAcquire(AlertCooldowns.Kind.CHAT, 1_000 + window - 1));
		assertTrue(cooldowns.tryAcquire(AlertCooldowns.Kind.CHAT, 1_000 + window));
	}

	@Test
	void kindsAreIndependentAndResetClearsState() {
		AlertCooldowns cooldowns = new AlertCooldowns();

		assertTrue(cooldowns.tryAcquire(AlertCooldowns.Kind.SOUND, 5_000));
		assertTrue(cooldowns.tryAcquire(AlertCooldowns.Kind.PARTICLE, 5_000));
		assertFalse(cooldowns.tryAcquire(AlertCooldowns.Kind.SOUND, 5_100));

		cooldowns.reset(AlertCooldowns.Kind.SOUND);
		assertTrue(cooldowns.tryAcquire(AlertCooldowns.Kind.SOUND, 5_100));
		assertFalse(cooldowns.tryAcquire(AlertCooldowns.Kind.PARTICLE, 5_100));

		cooldowns.reset();
		assertTrue(cooldowns.tryAcquire(AlertCooldowns.Kind.PARTICLE, 5_100));
	}
}
