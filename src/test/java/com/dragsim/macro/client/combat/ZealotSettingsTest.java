package com.dragsim.macro.client.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ZealotSettingsTest {

	@Test
	void roundTripClampsAndPersistsAtomically(@TempDir Path dir) {
		Path file = dir.resolve("dragsimmacro-zealot.json");
		ZealotSettings s = new ZealotSettings(file);
		assertTrue(s.setTargetBruiser(true));
		assertTrue(s.setWeaponMode(ZealotWeaponMode.DEATH_BOW));
		assertTrue(s.setWeaponSlot(99));
		assertTrue(s.setWarpSlot(0));
		assertTrue(s.setWeaponRange(22.5));
		assertTrue(s.setBowRange(36.0));
		assertTrue(s.setWeaponCooldownOverrideMs(500L));
		assertTrue(s.setAutoWarp(false));
		assertTrue(s.setTurnSpeedDps(Double.NaN));

		assertEquals(ZealotWeaponMode.DEATH_BOW, s.getWeaponMode());
		assertEquals(9, s.getWeaponSlot());
		assertEquals(1, s.getWarpSlot());
		assertEquals(36.0, s.getBowRange(), 1e-9);
		assertEquals(ZealotSettings.DEFAULT_TURN_SPEED_DPS, s.getTurnSpeedDps(), 1e-9);
		assertTrue(Files.exists(file));

		ZealotSettings reloaded = new ZealotSettings(file);
		reloaded.load();
		assertTrue(reloaded.isTargetBruiser());
		assertEquals(ZealotWeaponMode.DEATH_BOW, reloaded.getWeaponMode());
		assertEquals(9, reloaded.getWeaponSlot());
		assertEquals(1, reloaded.getWarpSlot());
		assertEquals(22.5, reloaded.getWeaponRange(), 1e-9);
		assertEquals(36.0, reloaded.getBowRange(), 1e-9);
		assertEquals(500L, reloaded.getWeaponCooldownOverrideMs());
		assertFalse(reloaded.isAutoWarp());
	}

	@Test
	void parseToleratesInvalidFieldTypesAndRejectsUnsupportedSchema() {
		ZealotSettings s = new ZealotSettings();
		s.parse("""
				{
				  "schemaVersion": 1,
				  "weaponSlot": "not-a-number",
				  "weaponRange": 25.0,
				  "autoWarp": "bad-bool",
				  "warpMaxChained": 99
				}
				""");
		assertEquals(1, s.getWeaponSlot());
		assertEquals(25.0, s.getWeaponRange(), 1e-9);
		assertTrue(s.isAutoWarp());
		assertEquals(ZealotSettings.MAX_WARP_CHAIN, s.getWarpMaxChained());

		assertThrows(IllegalArgumentException.class, () -> s.parse("{\"schemaVersion\": 99}"));
	}

	@Test
	void saveFailureRollsBackInMemoryValue(@TempDir Path dir) throws Exception {
		// Using an existing directory as target file path forces AtomicJsonFile move to fail.
		Path unwritable = dir.resolve("blocked");
		Files.createDirectory(unwritable);
		ZealotSettings s = new ZealotSettings(unwritable);
		assertFalse(s.setWeaponSlot(5));
		assertEquals(1, s.getWeaponSlot());
	}
}
