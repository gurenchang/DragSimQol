package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.HeldKeySlot;
import com.dragsim.macro.client.core.PhysicalInput;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Owns movement keys (W/A/S/D/Sprint/Jump) and optional short right-click weapon holds ({@code keyUse})
 * for the Zealot Bot via {@link HeldKeySlot}, ensuring releases never overwrite keys the player physically holds.
 */
public final class ZealotInputSession {
	public record MoveWant(boolean forward, boolean backward, boolean left, boolean right,
			boolean sprint, boolean jump) {
		public static MoveWant none() {
			return new MoveWant(false, false, false, false, false, false);
		}
	}

	private final HeldKeySlot forward = new HeldKeySlot();
	private final HeldKeySlot backward = new HeldKeySlot();
	private final HeldKeySlot left = new HeldKeySlot();
	private final HeldKeySlot right = new HeldKeySlot();
	private final HeldKeySlot sprint = new HeldKeySlot();
	private final HeldKeySlot jump = new HeldKeySlot();
	private final HeldKeySlot use = new HeldKeySlot();

	public void apply(Minecraft mc, MoveWant want) {
		if (mc == null || mc.options == null) return;
		MoveWant w = want == null ? MoveWant.none() : want;
		applySlot(mc, forward, w.forward(), mc.options.keyUp);
		applySlot(mc, backward, w.backward(), mc.options.keyDown);
		applySlot(mc, left, w.left(), mc.options.keyLeft);
		applySlot(mc, right, w.right(), mc.options.keyRight);
		applySlot(mc, sprint, w.sprint(), mc.options.keySprint);
		applySlot(mc, jump, w.jump(), mc.options.keyJump);
	}

	public void setUseHeld(Minecraft mc, boolean hold) {
		if (mc == null || mc.options == null) return;
		applySlot(mc, use, hold, mc.options.keyUse);
	}

	public void releaseMovement(Minecraft mc) {
		if (mc == null || mc.options == null) return;
		releaseSlot(mc, forward, mc.options.keyUp);
		releaseSlot(mc, backward, mc.options.keyDown);
		releaseSlot(mc, left, mc.options.keyLeft);
		releaseSlot(mc, right, mc.options.keyRight);
		releaseSlot(mc, sprint, mc.options.keySprint);
		releaseSlot(mc, jump, mc.options.keyJump);
	}

	public void releaseAll(Minecraft mc) {
		if (mc == null || mc.options == null) {
			clearAll();
			return;
		}
		releaseMovement(mc);
		releaseSlot(mc, use, mc.options.keyUse);
	}

	public void clearAll() {
		forward.clearOwnership();
		backward.clearOwnership();
		left.clearOwnership();
		right.clearOwnership();
		sprint.clearOwnership();
		jump.clearOwnership();
		use.clearOwnership();
	}

	private static void applySlot(Minecraft mc, HeldKeySlot slot, boolean want, KeyMapping key) {
		Boolean phys = PhysicalInput.tryReadDown(mc, key);
		slot.apply(want, phys, key::setDown);
	}

	private static void releaseSlot(Minecraft mc, HeldKeySlot slot, KeyMapping key) {
		Boolean phys = PhysicalInput.tryReadDown(mc, key);
		slot.release(phys, key::setDown);
	}
}
