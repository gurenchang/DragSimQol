package com.dragsim.macro.client.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dragsim.macro.client.render.EspMode;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CoreUtilitiesTest {
	@Test
	void rotationMathWrapsAndComputesAngles() {
		assertEquals(0.0, RotationMath.wrapDegrees(360.0), 1e-9);
		assertEquals(-180.0, RotationMath.wrapDegrees(180.0), 1e-9);
		assertEquals(2.0, RotationMath.yawDelta(-179.0, 179.0), 1e-9);
		assertEquals(-2.0, RotationMath.yawDelta(179.0, -179.0), 1e-9);
		// Looking along +Z (south) in Minecraft is yaw 0; +X (east) is yaw -90
		assertEquals(0.0, RotationMath.wrapDegrees(RotationMath.targetYaw(0.0, 1.0)), 1e-9);
		assertEquals(-90.0, RotationMath.wrapDegrees(RotationMath.targetYaw(1.0, 0.0)), 1e-9);
		assertEquals(-45.0, RotationMath.targetPitch(1.0, 1.0), 1e-9);
		assertEquals(0.0, RotationMath.smoothstep01(-1.0), 1e-9);
		assertEquals(0.5, RotationMath.smoothstep01(0.5), 1e-9);
		assertEquals(1.0, RotationMath.smoothstep01(2.0), 1e-9);
	}

	@Test
	void atomicJsonFileWritesAndLeavesNoTmp(@TempDir Path dir) throws Exception {
		Path file = dir.resolve("nested/settings.json");
		AtomicJsonFile.writeString(file, "{\"ok\":true}");
		assertEquals("{\"ok\":true}", Files.readString(file));
		assertFalse(Files.exists(dir.resolve("nested/settings.json.tmp")));
	}

	@Test
	void stopReasonsFormatsKnownAndFallbackCodes() {
		assertEquals("stopped from GUI", StopReasons.display("GUI_STOP"));
		assertEquals("drill out of fuel", StopReasons.display("OUT_OF_FUEL"));
		assertEquals("custom code", StopReasons.display("CUSTOM_CODE"));
		assertEquals("stopped", StopReasons.display(null));
	}

	@Test
	void macroConfigRoundTripClampsAndEnumFallbacks() {
		String json = """
				{
				  "espMode": "BOGUS",
				  "bonemerangReturnSlot": 99,
				  "bonemerangThrowIntervalTicks": 0,
				  "autoClickerMinCps": 18.0,
				  "autoClickerMaxCps": 10.0
				}
				""";
		MacroConfig cfg = MacroConfig.fromJson(json);
		assertNotNull(cfg);
		assertEquals(EspMode.OFF, cfg.getEspMode());
		assertEquals(9, cfg.getBonemerangReturnSlot());
		assertEquals(1, cfg.getBonemerangThrowIntervalTicks());
		// Min is clamped to never exceed max
		assertEquals(10.0, cfg.getAutoClickerMaxCps(), 1e-9);
		assertEquals(10.0, cfg.getAutoClickerMinCps(), 1e-9);

		// Legacy "NORMAL" and "DEBUG" espMode values migrate cleanly to MODERN
		assertEquals(EspMode.MODERN, MacroConfig.fromJson("{\"espMode\":\"NORMAL\"}").getEspMode());
		assertEquals(EspMode.MODERN, MacroConfig.fromJson("{\"espMode\":\"DEBUG\"}").getEspMode());
		assertEquals(EspMode.MINIMAL, MacroConfig.fromJson("{\"espMode\":\"MINIMAL\"}").getEspMode());

		// Round-trip serialization preserves defaults & values
		cfg.espMode = EspMode.MODERN.name();
		MacroConfig reloaded = MacroConfig.fromJson(MacroConfig.toJson(cfg));
		assertEquals(EspMode.MODERN, reloaded.getEspMode());
		assertTrue(reloaded.breakResetFix);
	}
}
