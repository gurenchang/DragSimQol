package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.ChatFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

/**
 * Parses weapon ability stats from item lore (e.g., {@code Cooldown: 1s}, {@code Mana Cost: 40}),
 * detects left-click Shortbows (e.g. Death Bow: {@code Shortbow: Instantly shoots!}),
 * and reads live mana from the DragSim action bar ({@code ✎ Mana 704/735}).
 */
public final class WeaponLoreParser {
	public static final long DEFAULT_WEAPON_COOLDOWN_MS = 1_000L;
	/** Observed DragSim Shortbow (Death Bow) arrow spawn cadence (~250 ms with Bonus Attack Speed). */
	public static final long DEFAULT_SHORTBOW_COOLDOWN_MS = 250L;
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

	/** Detects whether an item is a left-click Shortbow (e.g. Death Bow, Juju, Terminator). */
	public static boolean isShortbow(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return false;
		}
		String name = stack.getHoverName() != null ? stack.getHoverName().getString() : "";
		ItemLore lore = stack.get(DataComponents.LORE);
		List<String> lines = lore != null
				? lore.lines().stream().map(Component::getString).toList()
				: List.of();
		return isShortbow(name, lines, stack.getItem() instanceof BowItem);
	}

	/** Pure Shortbow / Death Bow detector (Minecraft-independent). */
	public static boolean isShortbow(String displayName, List<String> loreLines, boolean isBowItem) {
		if (displayName != null) {
			String lower = ChatFormat.stripLegacy(displayName).toLowerCase(java.util.Locale.ROOT);
			if (lower.contains("death bow") || lower.contains("shortbow")
					|| lower.contains("juju") || lower.contains("terminator")) {
				return true;
			}
		}
		if (loreLines != null) {
			for (String raw : loreLines) {
				if (raw == null) continue;
				String lower = ChatFormat.stripLegacy(raw).toLowerCase(java.util.Locale.ROOT);
				if (lower.contains("shortbow") || lower.contains("death bow")) {
					return true;
				}
			}
		}
		return false;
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
