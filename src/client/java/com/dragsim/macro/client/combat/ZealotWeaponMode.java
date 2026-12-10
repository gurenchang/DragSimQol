package com.dragsim.macro.client.combat;

import java.util.Locale;

/**
 * Combat weapon firing mode for the Zealot Bot.
 *
 * <ul>
 *   <li>{@link #AUTO}: detects Shortbows / Death Bow from Slot item &amp; lore, else uses Right-Click Ability mode.</li>
 *   <li>{@link #ABILITY}: right-click ability weapons (e.g. Flower of Truth: 1 s CT, 3-mob bounce, homing).</li>
 *   <li>{@link #DEATH_BOW}: left-click Shortbows (e.g. Death Bow: ~0.25 s CT, 8-mob bounce, 0 mana, arrow ballistics).</li>
 * </ul>
 */
public enum ZealotWeaponMode {
	AUTO("Auto"),
	ABILITY("Ability (FoT)"),
	DEATH_BOW("Death Bow");

	private final String label;

	ZealotWeaponMode(String label) {
		this.label = label;
	}

	public String label() {
		return label;
	}

	public static ZealotWeaponMode fromConfig(String raw) {
		if (raw == null || raw.isBlank()) {
			return AUTO;
		}
		String norm = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
		return switch (norm) {
			case "ABILITY", "FOT", "RIGHT_CLICK", "ABILITY_(FOT)" -> ABILITY;
			case "DEATH_BOW", "DEATHBOW", "BOW", "SHORTBOW" -> DEATH_BOW;
			default -> AUTO;
		};
	}

	public static ZealotWeaponMode fromLabel(String label) {
		if (label == null) return AUTO;
		for (ZealotWeaponMode m : values()) {
			if (m.label.equalsIgnoreCase(label.trim())) {
				return m;
			}
		}
		return fromConfig(label);
	}
}
