package com.dragsim.macro.client.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dragsim.macro.client.core.ChatFormat.Role;
import com.dragsim.macro.client.core.ChatFormat.Segment;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class MacroToastsTest {
	@AfterEach
	void clearToasts() {
		MacroToasts.clear();
	}

	@Test
	void toastSplitsHeadlineAndDetailWithoutPrefix() {
		MacroToasts.push("[DragSim] Mining Bot OFF — manual stop", false, 0);
		MacroToasts.Toast t = MacroToasts.visible(0).getFirst();
		assertEquals(Role.OFF, t.severity());
		assertEquals("Mining Bot OFF", joined(t.headline()));
		assertEquals("manual stop", joined(t.detail()));
	}

	@Test
	void repeatedToastBumpsCountAndExpires() {
		MacroToasts.push("[DragSim] Macro ON", false, 0);
		MacroToasts.push("[DragSim] Macro ON", false, 1_000);
		List<MacroToasts.Toast> shown = MacroToasts.visible(1_000);
		assertEquals(1, shown.size());
		assertEquals(2, shown.getFirst().count());
		assertTrue(MacroToasts.visible(1_000 + MacroToasts.LIFE_MS).isEmpty());
	}

	@Test
	void alertToastIsRedAndKeepsAtMostFour() {
		MacroToasts.push("Player nearby — Steve (12m)", true, 0);
		MacroToasts.Toast alert = MacroToasts.visible(0).getFirst();
		assertEquals(Role.ERROR, alert.severity());
		assertEquals(Role.ERROR, alert.headline().getFirst().role());
		for (int i = 0; i < 6; i++) MacroToasts.push("[DragSim] message " + i, false, 1);
		assertEquals(MacroToasts.MAX_VISIBLE, MacroToasts.visible(1).size());
	}

	private static String joined(List<Segment> segments) {
		StringBuilder sb = new StringBuilder();
		for (Segment s : segments) sb.append(s.text());
		return sb.toString();
	}
}
