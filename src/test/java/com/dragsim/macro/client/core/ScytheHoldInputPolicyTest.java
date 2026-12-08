package com.dragsim.macro.client.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dragsim.macro.client.core.ScytheHoldInputPolicy.Action;
import com.dragsim.macro.client.core.ScytheHoldInputPolicy.State;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/**
 * Exhaustive truth-table test for {@link ScytheHoldInputPolicy} (all 8 boolean combinations)
 * plus ownership transition tests for {@link HeldKeySlot}.
 */
class ScytheHoldInputPolicyTest {
	private record Case(boolean shouldHold, boolean pressedByUs, boolean physicalDown, Action expected) {
	}

	@Test
	void completeTruthTable() {
		List<Case> cases = List.of(
				new Case(true, false, false, Action.PRESS),
				new Case(true, false, true, Action.KEEP),
				new Case(true, true, false, Action.KEEP),
				new Case(true, true, true, Action.KEEP),
				new Case(false, false, false, Action.LEAVE),
				new Case(false, false, true, Action.LEAVE),
				new Case(false, true, false, Action.RELEASE),
				new Case(false, true, true, Action.LEAVE));
		for (Case c : cases) {
			assertEquals(c.expected(),
					ScytheHoldInputPolicy.next(new State(c.shouldHold(), c.pressedByUs(), c.physicalDown())),
					() -> "state=" + c);
		}
	}

	@Test
	void heldKeySlotRespectsPhysicalInputAndReleasesOwnedPresses() {
		HeldKeySlot slot = new HeldKeySlot();
		AtomicBoolean keyDown = new AtomicBoolean(false);

		// Press when not physically held -> macro owns the key
		assertEquals(Action.PRESS, slot.apply(true, false, keyDown::set));
		assertTrue(slot.isOwned());
		assertTrue(keyDown.get());

		// Releasing while user physically holds -> drops ownership without clearing keyDown
		assertEquals(Action.LEAVE, slot.release(true, keyDown::set));
		assertFalse(slot.isOwned());
		assertTrue(keyDown.get());

		// Re-press then release when physical state is null (unknown) -> must release
		slot.apply(true, false, keyDown::set);
		assertEquals(Action.RELEASE, slot.release(null, keyDown::set));
		assertFalse(slot.isOwned());
		assertFalse(keyDown.get());
	}
}
