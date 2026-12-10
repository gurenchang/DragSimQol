package com.dragsim.macro.client.core;

import java.util.function.Consumer;

/**
 * Reusable ownership tracker for a single macro-controlled held key.
 * Delegates press/keep/release/leave decisions to {@link ScytheHoldInputPolicy} so
 * macro releases never clobber a key that the player is physically holding.
 */
public final class HeldKeySlot {
	private boolean owned;

	public boolean isOwned() {
		return owned;
	}

	/**
	 * Applies {@code shouldHold} for this key, returning the resulting policy action.
	 * {@code physicalDown} may be {@code null} if physical state cannot be read (treated as {@code false}).
	 */
	public ScytheHoldInputPolicy.Action apply(boolean shouldHold, Boolean physicalDown,
			Consumer<Boolean> setKeyDown) {
		boolean physical = Boolean.TRUE.equals(physicalDown);
		ScytheHoldInputPolicy.Action action = ScytheHoldInputPolicy.next(
				new ScytheHoldInputPolicy.State(shouldHold, owned, physical));
		switch (action) {
			case PRESS -> {
				setKeyDown.accept(true);
				owned = true;
			}
			case KEEP -> {
				if (owned) {
					setKeyDown.accept(true);
				}
			}
			case RELEASE -> {
				setKeyDown.accept(false);
				owned = false;
			}
			case LEAVE -> {
				if (!shouldHold && owned) {
					owned = false;
				}
			}
		}
		return action;
	}

	/** Releases the key if owned by the macro and not physically pressed by the user. */
	public ScytheHoldInputPolicy.Action release(Boolean physicalDown, Consumer<Boolean> setKeyDown) {
		return apply(false, physicalDown, setKeyDown);
	}

	/** Drops ownership state without touching Minecraft input (e.g. after world loss). */
	public void clearOwnership() {
		owned = false;
	}

	/**
	 * Applies a desired pressed state to either a normal hold key or a Minecraft {@code ToggleKeyMapping}.
	 * In toggle mode (e.g. {@code toggleSprint:true}), {@code setDown(true)} inverts the key's state on
	 * every call, so it is only called when {@code currentlyDown != wantDown}.
	 */
	public static void writeKeyState(boolean wantDown, boolean toggleMode, boolean currentlyDown,
			Consumer<Boolean> setDown) {
		if (toggleMode) {
			if (currentlyDown != wantDown) {
				setDown.accept(true);
			}
		} else {
			setDown.accept(wantDown);
		}
	}
}
