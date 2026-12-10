package com.dragsim.macro.client.core;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/**
 * Reads physical keyboard / mouse button state via GLFW directly, ignoring any
 * synthetic state written onto Minecraft's {@link KeyMapping} instances by macros.
 */
public final class PhysicalInput {
	private PhysicalInput() {
	}

	/**
	 * Returns whether the key or mouse button bound to {@code mapping} is physically pressed
	 * right now. Returns {@code false} if the game window is inactive or the mapping is unbound.
	 */
	public static boolean isDown(Minecraft mc, KeyMapping mapping) {
		if (mc == null || mapping == null || !mc.isWindowActive() || mc.options == null || mc.getWindow() == null) {
			return false;
		}
		try {
			InputConstants.Key key = KeyMappingHelper.getBoundKeyOf(mapping);
			if (key == null || key.getValue() < 0) {
				return false;
			}
			if (key.getType() == InputConstants.Type.KEYSYM) {
				return InputConstants.isKeyDown(mc.getWindow(), key.getValue());
			}
			if (key.getType() == InputConstants.Type.MOUSE) {
				return GLFW.glfwGetMouseButton(mc.getWindow().handle(), key.getValue()) == GLFW.GLFW_PRESS;
			}
			return false;
		} catch (Exception e) {
			return false;
		}
	}

	/**
	 * Returns the physical press state as a tri-state {@link Boolean}, or {@code null} when
	 * it cannot be observed (e.g. window inactive, unbound key, or GLFW read failure).
	 */
	public static Boolean tryReadDown(Minecraft mc, KeyMapping mapping) {
		if (mc == null || mapping == null || !mc.isWindowActive() || mc.options == null || mc.getWindow() == null) {
			return null;
		}
		try {
			InputConstants.Key key = KeyMappingHelper.getBoundKeyOf(mapping);
			if (key == null || key.getValue() < 0) {
				return null;
			}
			if (key.getType() == InputConstants.Type.KEYSYM) {
				return InputConstants.isKeyDown(mc.getWindow(), key.getValue());
			}
			if (key.getType() == InputConstants.Type.MOUSE) {
				return GLFW.glfwGetMouseButton(mc.getWindow().handle(), key.getValue()) == GLFW.GLFW_PRESS;
			}
			return null;
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * Writes a desired pressed state to {@code mapping}, respecting Minecraft's {@code toggleSprint}
	 * and {@code toggleCrouch} options so toggle keys never blink on/off every tick.
	 */
	public static void setKeyDown(Minecraft mc, KeyMapping mapping, boolean wantDown) {
		if (mapping == null) return;
		HeldKeySlot.writeKeyState(wantDown, isToggleMode(mc, mapping), mapping.isDown(), mapping::setDown);
	}

	/** Whether {@code mapping} currently behaves as a toggle key in Minecraft's Options. */
	public static boolean isToggleMode(Minecraft mc, KeyMapping mapping) {
		if (mc == null || mc.options == null || mapping == null) return false;
		if (mapping == mc.options.keySprint) {
			return Boolean.TRUE.equals(mc.options.toggleSprint().get());
		}
		if (mapping == mc.options.keyShift) {
			return Boolean.TRUE.equals(mc.options.toggleCrouch().get());
		}
		return false;
	}
}
