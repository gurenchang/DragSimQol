package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.ChatFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

/**
 * Parses right-click weapon ability stats from item lore (e.g., {@code Cooldown: 1s},
 * {@code Mana Cost: 40}) and live mana from the DragSim action bar ({@code ✎ Mana 704/735}).
 */
public final class WeaponLoreParser {
	public static final long DEFAULT_WEAPON_COOLDOWN_MS = 1_000L;
	public static final long DEFAULT_WARP_COOLDOWN_MS = 100L;

	private static final Pattern COOLDOWN = Pattern.compile("(?i)cooldown\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)\\s*s");
	private static final Pattern MANA_COST = Pattern.compile("(?i)mana\\s+cost\\s*:\\s*([0-9,]+)");
	private static final Pattern ACTION_BAR_MANA = Pattern.compile("(?i)mana\\s+([0-9,]+)\\s*/\\s*([0-9,]+)");

	public record AbilityInfo(long cooldownMs, int manaCost) {
	}

	public record ManaReading(int current, int max) {
	}

	private WeaponLoreParser() {
	}

	/** Reads cooldown (ms, or -1 if absent) and mana cost (or -1 if absent) from an item's lore. */
	public static AbilityInfo readItem(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return new AbilityInfo(-1L, -1);
		}
		ItemLore lore = stack.get(DataComponents.LORE);
		if (lore == null) {
			return new AbilityInfo(-1L, -1);
		}
		return parseLore(lore.lines().stream().map(Component::getString).toList());
	}

	/** Pure parser for lore lines (Minecraft-independent). */
	public static AbilityInfo parseLore(List<String> lines) {
		long cooldownMs = -1L;
		int manaCost = -1;
		if (lines == null) {
			return new AbilityInfo(-1L, -1);
		}
		for (String raw : lines) {
			String plain = ChatFormat.stripLegacy(raw).trim();
			if (cooldownMs < 0) {
				Matcher m = COOLDOWN.matcher(plain);
				if (m.find()) {
					try {
						long ms = Math.round(Double.parseDouble(m.group(1)) * 1000.0);
						if (ms > 0) cooldownMs = ms;
					} catch (NumberFormatException ignored) {
					}
				}
			}
			if (manaCost < 0) {
				Matcher m = MANA_COST.matcher(plain);
				if (m.find()) {
					try {
						manaCost = Integer.parseInt(m.group(1).replace(",", ""));
					} catch (NumberFormatException ignored) {
					}
				}
			}
		}
		return new AbilityInfo(cooldownMs, manaCost);
	}

	/** Parses live mana from a DragSim action-bar string (e.g. {@code ✎ Mana 704/735}), or null. */
	public static ManaReading parseActionBarMana(String rawActionBar) {
		if (rawActionBar == null || rawActionBar.isEmpty()) {
			return null;
		}
		String plain = ChatFormat.stripLegacy(rawActionBar);
		Matcher m = ACTION_BAR_MANA.matcher(plain);
		if (!m.find()) {
			return null;
		}
		try {
			int cur = Integer.parseInt(m.group(1).replace(",", ""));
			int max = Integer.parseInt(m.group(2).replace(",", ""));
			return max > 0 ? new ManaReading(cur, max) : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
