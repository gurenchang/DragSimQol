package com.dragsim.macro.client.mining;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

class MiningBotHudLogicTest {
	@Test
	void statsCountAndFreezeAtStop() {
		MiningBotStats stats = new MiningBotStats();
		assertFalse(stats.hasSession());
		stats.start(1_000);
		stats.recordMined();
		stats.recordMined();
		stats.recordTimeout();
		assertEquals(-1, stats.perMinute(5_000), 0.0);
		assertEquals(4.0, stats.perMinute(31_000), 1e-9);
		stats.stop(31_000);
		assertEquals(30_000, stats.elapsedMs(90_000));
		assertEquals(2, stats.mined());
		assertEquals(1, stats.timeouts());
		stats.start(100_000);
		assertEquals(0, stats.mined());
		assertEquals(-1, stats.stoppedAt());
	}

	@Test
	void idleCountsFromStartThenLastBlockAndStopsWithSession() {
		MiningBotStats stats = new MiningBotStats();
		assertEquals(-1, stats.idleMs(5_000));
		stats.start(1_000);
		assertEquals(4_000, stats.idleMs(5_000));
		stats.recordMined(20_000);
		assertEquals(5_000, stats.idleMs(25_000));
		stats.stop(30_000);
		assertEquals(-1, stats.idleMs(60_000));
	}

	@Test
	void durationFormat() {
		assertEquals("0:00", MiningBotStats.duration(0));
		assertEquals("1:05", MiningBotStats.duration(65_400));
		assertEquals("1:00:01", MiningBotStats.duration(3_601_000));
	}

	@Test
	void initialFlashIsZeroWithoutOverflow() {
		assertEquals(0f, MiningBotHud.flashStrength(1_700_000_000_000L, -1L), 0f);
		assertEquals(0f, MiningBotHud.flashStrength(500L, 1_000L), 0f);
		assertEquals(1f, MiningBotHud.flashStrength(1_000L, 1_000L), 1e-6f);
		assertEquals(0.5f, MiningBotHud.flashStrength(1_000L + MiningBotHud.FLASH_MS / 2, 1_000L), 1e-6f);
		assertEquals(0f, MiningBotHud.flashStrength(1_000L + MiningBotHud.FLASH_MS, 1_000L), 0f);
	}
}
