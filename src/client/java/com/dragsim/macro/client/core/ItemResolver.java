package com.dragsim.macro.client.core;

import net.minecraft.world.item.ItemStack;

/** Display-name normalization helper for items across macros and commands. */
public final class ItemResolver {
	private ItemResolver() {
	}

	/** Strips legacy Minecraft formatting codes ({@code §x}) and trims whitespace. */
	public static String normalizeDisplayName(String raw) {
		return ChatFormat.stripLegacy(raw).trim();
	}

	/** Normalized display name of an {@link ItemStack} (empty string if null/empty). */
	public static String displayNameOf(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return "";
		}
		return normalizeDisplayName(stack.getHoverName().getString());
	}
}
