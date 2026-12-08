package com.dragsim.macro.client.mining;

import com.dragsim.macro.client.core.HeldKeySlot;

/** Attack-only input ownership. This class has no movement/use key surface. */
public final class MiningBotInputSession {
	public interface Input {
		boolean physicalAttackDown();
		void setAttackDown(boolean down);
	}

	private final HeldKeySlot attack = new HeldKeySlot();

	public void update(Input input, boolean hold, boolean focused) {
		boolean physical = focused && input.physicalAttackDown();
		attack.apply(hold, physical, input::setAttackDown);
	}

	public void release(Input input, boolean focused) {
		boolean physical = focused && input.physicalAttackDown();
		attack.release(physical, input::setAttackDown);
	}

	public boolean ownsAttack() {
		return attack.isOwned();
	}
}
