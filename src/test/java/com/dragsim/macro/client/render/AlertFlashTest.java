package com.dragsim.macro.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AlertFlashTest {
	@Test
	void flashPulsesAndEnds() {
		assertEquals(1f, AlertFlash.intensity(0, AlertFlash.DURATION_MS), 1e-6);
		assertTrue(AlertFlash.intensity(AlertFlash.PULSE_MS / 2, AlertFlash.DURATION_MS)
				< AlertFlash.intensity(AlertFlash.PULSE_MS, AlertFlash.DURATION_MS));
		assertEquals(0f, AlertFlash.intensity(AlertFlash.DURATION_MS, AlertFlash.DURATION_MS), 0f);
	}

	@Test
	void alertCornerSpanShrinksInward() {
		assertEquals(120, AlertFlash.cornerSpan(0, 120));
		assertTrue(AlertFlash.cornerSpan(10, 120) < AlertFlash.cornerSpan(5, 120));
		assertEquals(0, AlertFlash.cornerSpan(1_000, 120));
	}
}
