package com.dragsim.macro.client.combat;

import java.util.Random;

/**
 * Pure, exact-tick state machine for Slot 2 teleport bursts (AOTE/AOTV).
 *
 * Delay values represent exact tick intervals between actions (no off-by-1 drift):
 *   - Switch -> 1st TP:   1..4 ticks (50..200 ms, manual median ~100 ms)
 *   - Chained TP gap:     3..7 ticks (150..350 ms, manual median ~250..300 ms)
 *   - Last TP -> Slot 1:  3..8 ticks (150..400 ms, manual median ~250..300 ms)
 *
 * Also locks the obstacle-cleared (yaw, pitch) chosen before switching so safety checks
 * and actual teleport orientation stay aligned throughout the burst.
 */
public final class ZealotWarpPlan {
	public enum Action { WAIT, CLICK_WARP, SELECT_WARP_SLOT, RETURN_WEAPON_SLOT }

	static final int MIN_SWITCH_TICKS = 1;
	static final int MAX_SWITCH_TICKS = 4;
	static final int MIN_CHAIN_TICKS = 3;
	static final int MAX_CHAIN_TICKS = 7;
	static final int MIN_RETURN_TICKS = 3;
	static final int MAX_RETURN_TICKS = 8;

	private final Random random;
	private boolean active;
	private boolean returning;
	private int clicksRemaining;
	private int waitTicks;
	private double lockedYaw;
	private double lockedPitch;

	public ZealotWarpPlan() {
		this(new Random());
	}

	ZealotWarpPlan(Random random) {
		this.random = random;
	}

	public boolean isActive() { return active; }
	public double lockedYaw() { return lockedYaw; }
	public double lockedPitch() { return lockedPitch; }

	public void reset() {
		active = false;
		returning = false;
		clicksRemaining = 0;
		waitTicks = 0;
	}

	/** Starts a warp burst with randomized human-like tick delays. */
	public void start(int clicks, double yaw, double pitch) {
		startWithDelay(clicks, yaw, pitch, randRange(MIN_SWITCH_TICKS, MAX_SWITCH_TICKS));
	}

	/** Deterministic start for exact tick-count unit tests. */
	void startWithDelay(int clicks, double yaw, double pitch, int switchDelayTicks) {
		this.active = true;
		this.returning = false;
		this.clicksRemaining = Math.max(1, clicks);
		this.waitTicks = Math.max(1, switchDelayTicks);
		this.lockedYaw = yaw;
		this.lockedPitch = pitch;
	}

	/**
	 * Advances one END_CLIENT_TICK (actions returned execute on the next START_CLIENT_TICK).
	 * Decrementing before testing ensures a delay of N executes exactly N ticks after the prior action.
	 */
	public Action tick(boolean holdingWarpSlot, boolean safeToContinue) {
		if (!active) {
			return Action.WAIT;
		}
		if (--waitTicks > 0) {
			return Action.WAIT;
		}
		if (returning) {
			active = false;
			returning = false;
			return Action.RETURN_WEAPON_SLOT;
		}
		if (clicksRemaining <= 0 || !safeToContinue) {
			clicksRemaining = 0;
			returning = true;
			waitTicks = randRange(MIN_RETURN_TICKS, MAX_RETURN_TICKS);
			return Action.WAIT;
		}
		if (!holdingWarpSlot) {
			waitTicks = 1;
			return Action.SELECT_WARP_SLOT;
		}
		clicksRemaining--;
		if (clicksRemaining > 0) {
			waitTicks = randRange(MIN_CHAIN_TICKS, MAX_CHAIN_TICKS);
		} else {
			returning = true;
			waitTicks = randRange(MIN_RETURN_TICKS, MAX_RETURN_TICKS);
		}
		return Action.CLICK_WARP;
	}

	private int randRange(int minInclusive, int maxInclusive) {
		return minInclusive + random.nextInt(maxInclusive - minInclusive + 1);
	}
}
