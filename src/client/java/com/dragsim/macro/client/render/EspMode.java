package com.dragsim.macro.client.render;

/** Visual style for the Zealot ESP overlay. */
public enum EspMode {
	OFF("Off"),
	MODERN("Modern 3D"),
	MINIMAL("Minimal Halo");

	public final String label;

	EspMode(String label) {
		this.label = label;
	}

	public static EspMode fromLabelOrName(String raw) {
		if (raw == null || raw.isBlank()) return OFF;
		for (EspMode m : values()) {
			if (m.name().equalsIgnoreCase(raw) || m.label.equalsIgnoreCase(raw)) {
				return m;
			}
		}
		// Migrate legacy NORMAL / DEBUG config values seamlessly to MODERN.
		if ("NORMAL".equalsIgnoreCase(raw) || "DEBUG".equalsIgnoreCase(raw)) {
			return MODERN;
		}
		return OFF;
	}
}
