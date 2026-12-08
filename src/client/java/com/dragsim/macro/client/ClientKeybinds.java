package com.dragsim.macro.client;

import com.dragsim.macro.DragsimMacroMod;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

/**
 * Registers all client keybindings under a single shared {@link KeyMapping.Category}.
 * Keeping category registration here guarantees the identifier is registered exactly once.
 */
final class ClientKeybinds {
	private static final KeyMapping.Category DRAGSIM_CATEGORY =
			KeyMapping.Category.register(DragsimMacroMod.id("controls"));

	final KeyMapping gui;
	final KeyMapping zealotToggle;
	final KeyMapping miningToggle;
	final KeyMapping miningBotToggle;
	final KeyMapping stealth;
	final KeyMapping bonemerang;

	private ClientKeybinds(KeyMapping gui, KeyMapping zealotToggle, KeyMapping miningToggle,
			KeyMapping miningBotToggle, KeyMapping stealth, KeyMapping bonemerang) {
		this.gui = gui;
		this.zealotToggle = zealotToggle;
		this.miningToggle = miningToggle;
		this.miningBotToggle = miningBotToggle;
		this.stealth = stealth;
		this.bonemerang = bonemerang;
	}

	static ClientKeybinds registerAll() {
		return new ClientKeybinds(
				register("key.dragsimmacro.gui", GLFW.GLFW_KEY_UNKNOWN),
				register("key.dragsimmacro.macro_toggle", GLFW.GLFW_KEY_G),
				register("key.dragsimmacro.mining_toggle", GLFW.GLFW_KEY_H),
				register("key.dragsimmacro.obsidian_toggle", GLFW.GLFW_KEY_J),
				register("key.dragsimmacro.stealth_toggle", GLFW.GLFW_KEY_UNKNOWN),
				register("key.dragsimmacro.bonemerang_throw", GLFW.GLFW_KEY_UNKNOWN));
	}

	private static KeyMapping register(String translationKey, int defaultKey) {
		return KeyMappingHelper.registerKeyMapping(new KeyMapping(
				translationKey,
				InputConstants.Type.KEYSYM,
				defaultKey,
				DRAGSIM_CATEGORY));
	}

	/** Drains all queued clicks on {@code mapping} and returns {@code true} if pressed at least once. */
	static boolean consumePressed(KeyMapping mapping) {
		boolean pressed = false;
		while (mapping.consumeClick()) {
			pressed = true;
		}
		return pressed;
	}
}
