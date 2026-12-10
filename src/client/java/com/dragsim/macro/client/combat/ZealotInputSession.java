package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.HeldKeySlot;
import com.dragsim.macro.client.core.PhysicalInput;
import java.util.Random;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Owns movement keys (W/A/S/D/Sprint/Jump) and optional short right-click weapon holds ({@code keyUse})
 * for the Zealot Bot via {@link HeldKeySlot}, ensuring:
 * <ul>
 *   <li>Releases never overwrite keys the player physically holds.</li>
 *   <li>{@code toggleSprint:true} is toggled cleanly without per-tick 20 Hz blinking.</li>
 *   <li>Jumps are held for a natural 2..5 ticks (100..250 ms) instead of 1-tick pulses.</li>
 *   <li>W&lt;-&gt;S reversals include a natural 1-tick neutral gap (unless urgent mid-air braking).</li>
 *   <li>Brief A/D strafe presses hold at least 2 ticks to avoid 1-tick lateral blips.</li>
 * </ul>
 */
public final class ZealotInputSession {
	public record MoveWant(boolean forward, boolean backward, boolean left, boolean right,
			boolean sprint, boolean jump) {
		public static MoveWant none() {
			return new MoveWant(false, false, false, false, false, false);
		}
	}

	static final int MIN_JUMP_HOLD_TICKS = 2;
	static final int MAX_JUMP_HOLD_TICKS = 5;

	private final Random random;
	private final HeldKeySlot forward = new HeldKeySlot();
	private final HeldKeySlot backward = new HeldKeySlot();
	private final HeldKeySlot left = new HeldKeySlot();
	private final HeldKeySlot right = new HeldKeySlot();
	private final HeldKeySlot sprint = new HeldKeySlot();
	private final HeldKeySlot jump = new HeldKeySlot();
	private final HeldKeySlot use = new HeldKeySlot();

	private MoveWant lastApplied = MoveWant.none();
	private boolean prevRawJump;
	private int jumpHoldTicks;
	private int leftHoldTicks;
	private int rightHoldTicks;

	public ZealotInputSession() {
		this(new Random());
	}

	ZealotInputSession(Random random) {
		this.random = random;
	}

	public MoveWant lastMove() {
		return lastApplied;
	}

	public void apply(Minecraft mc, MoveWant want) {
		apply(mc, want, false);
	}

	public void apply(Minecraft mc, MoveWant want, boolean urgentBrake) {
		if (mc == null || mc.options == null) return;
		MoveWant effective = filterMovement(want == null ? MoveWant.none() : want, urgentBrake);
		applySlot(mc, forward, effective.forward(), mc.options.keyUp);
		applySlot(mc, backward, effective.backward(), mc.options.keyDown);
		applySlot(mc, left, effective.left(), mc.options.keyLeft);
		applySlot(mc, right, effective.right(), mc.options.keyRight);
		applySprintSlot(mc, effective);
		applySlot(mc, jump, effective.jump(), mc.options.keyJump);
	}

	/**
	 * Pure movement humanizer (Minecraft-independent, unit-testable):
	 * latches natural 2..5 tick jump holds, inserts a 1-tick W&lt;-&gt;S neutral gap on non-urgent
	 * reversals, and avoids 1-tick lateral A/D blips.
	 */
	MoveWant filterMovement(MoveWant raw, boolean urgentBrake) {
		boolean fwd = raw.forward();
		boolean back = raw.backward();
		boolean lft = raw.left();
		boolean rgt = raw.right();

		// 1-tick neutral gap on W <-> S reversal (finger physically lifts before pressing opposite key)
		if (!urgentBrake) {
			if ((lastApplied.forward() && back && !fwd) || (lastApplied.backward() && fwd && !back)) {
				fwd = false;
				back = false;
			}
			// Minimum 2-tick hold for A/D strafe presses while still moving (eliminates 1-tick blips)
			if (lft && !lastApplied.left()) {
				leftHoldTicks = 2;
			} else if (!lft && leftHoldTicks > 0 && !rgt && (fwd || back)) {
				lft = true;
			}
			if (rgt && !lastApplied.right()) {
				rightHoldTicks = 2;
			} else if (!rgt && rightHoldTicks > 0 && !lft && (fwd || back)) {
				rgt = true;
			}
		} else {
			leftHoldTicks = 0;
			rightHoldTicks = 0;
		}
		if (leftHoldTicks > 0) leftHoldTicks--;
		if (rightHoldTicks > 0) rightHoldTicks--;

		// Natural 2..5 tick jump hold on rising jump edge (avoids robotic 1-tick 50 ms pulses)
		boolean jmp = raw.jump();
		if (jmp && !prevRawJump) {
			jumpHoldTicks = MIN_JUMP_HOLD_TICKS + random.nextInt(MAX_JUMP_HOLD_TICKS - MIN_JUMP_HOLD_TICKS + 1);
		}
		prevRawJump = raw.jump();
		if (jumpHoldTicks > 0) {
			jmp = true;
			jumpHoldTicks--;
		}

		boolean spr = raw.sprint() && fwd && !back;
		MoveWant out = new MoveWant(fwd, back, lft, rgt, spr, jmp);
		lastApplied = out;
		return out;
	}

	public void setUseHeld(Minecraft mc, boolean hold) {
		if (mc == null || mc.options == null) return;
		applySlot(mc, use, hold, mc.options.keyUse);
	}

	public void releaseMovement(Minecraft mc) {
		resetMotionFilter();
		if (mc == null || mc.options == null) return;
		releaseSlot(mc, forward, mc.options.keyUp);
		releaseSlot(mc, backward, mc.options.keyDown);
		releaseSlot(mc, left, mc.options.keyLeft);
		releaseSlot(mc, right, mc.options.keyRight);
		releaseSlot(mc, sprint, mc.options.keySprint);
		releaseSlot(mc, jump, mc.options.keyJump);
	}

	public void releaseAll(Minecraft mc) {
		resetMotionFilter();
		if (mc == null || mc.options == null) {
			clearAll();
			return;
		}
		releaseMovement(mc);
		releaseSlot(mc, use, mc.options.keyUse);
	}

	public void clearAll() {
		resetMotionFilter();
		forward.clearOwnership();
		backward.clearOwnership();
		left.clearOwnership();
		right.clearOwnership();
		sprint.clearOwnership();
		jump.clearOwnership();
		use.clearOwnership();
	}

	private void resetMotionFilter() {
		lastApplied = MoveWant.none();
		prevRawJump = false;
		jumpHoldTicks = 0;
		leftHoldTicks = 0;
		rightHoldTicks = 0;
	}

	private void applySprintSlot(Minecraft mc, MoveWant effective) {
		KeyMapping key = mc.options.keySprint;
		if (PhysicalInput.isToggleMode(mc, key)) {
			// With toggleSprint:true, keep Toggle Sprint smoothly ON while moving/strafing (like a human)
			// instead of tapping Ctrl on/off every strafe. Only turn OFF on explicit no-sprint forward walk.
			boolean explicitSuppress = effective.forward() && !effective.sprint();
			boolean wantSprint = effective.sprint() || (sprint.isOwned() && !explicitSuppress);
			applySlot(mc, sprint, wantSprint, key);
		} else {
			applySlot(mc, sprint, effective.sprint(), key);
		}
	}

	private static void applySlot(Minecraft mc, HeldKeySlot slot, boolean want, KeyMapping key) {
		Boolean phys = PhysicalInput.tryReadDown(mc, key);
		slot.apply(want, phys, down -> PhysicalInput.setKeyDown(mc, key, down));
	}

	private static void releaseSlot(Minecraft mc, HeldKeySlot slot, KeyMapping key) {
		Boolean phys = PhysicalInput.tryReadDown(mc, key);
		slot.release(phys, down -> PhysicalInput.setKeyDown(mc, key, down));
	}
}
