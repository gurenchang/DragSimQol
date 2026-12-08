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

	@Test
	void expectedTeleportGateConsumesShortZeroRotationTpOnly() {
		AlertMonitor.ExpectedTeleportGate gate = new AlertMonitor.ExpectedTeleportGate();
		gate.expect(1_000L);
		// Staff rotation or long staff TP (> 15m) must NEVER be consumed/suppressed
		assertFalse(gate.consumeIfExpected(1_100L, 6.0, 20.0, 10.0));
		assertFalse(gate.consumeIfExpected(1_100L, 25.0, 0.0, 10.0));
		// Short zero-rotation own AOTE TP consumes the single token
		assertTrue(gate.consumeIfExpected(1_150L, 7.5, 0.0, 10.0));
		// Token is spent: a subsequent server TP must alert
		assertFalse(gate.consumeIfExpected(1_200L, 6.0, 0.0, 10.0));

		// Expired token does not suppress
		gate.expect(2_000L);
		assertFalse(gate.consumeIfExpected(2_000L + AlertMonitor.EXPECTED_TELEPORT_MS, 7.0, 0.0, 10.0));
	}
}
