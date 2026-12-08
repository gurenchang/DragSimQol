package com.dragsim.macro.client.route;

import com.dragsim.macro.client.core.HeldKeySlot;

/**
 * 採掘用の入力所有(Minecraft非依存)。attack/forward/backward/left/right/sprintの
 * 6系統をScytheHoldInputPolicyと同じ所有方針で管理する。
 * 非フォーカス中は物理入力を読まず、停止時は古い物理押下にかかわらず所有分を解除する。
 */
public final class RouteWalkerInputSession {
	public interface Input {
		boolean physicalAttackDown();

		boolean physicalForwardDown();

		/** 旧FakeInput実装との互換性のため、未実装時は物理未押下とする。 */
		default boolean physicalBackwardDown() {
			return false;
		}

		/** 旧FakeInput実装との互換性のため、未実装時は物理未押下とする。 */
		default boolean physicalLeftDown() {
			return false;
		}

		/** 旧FakeInput実装との互換性のため、未実装時は物理未押下とする。 */
		default boolean physicalRightDown() {
			return false;
		}

		boolean physicalSprintDown();

		void setAttackDown(boolean down);

		void setForwardDown(boolean down);

		/** 旧FakeInput実装との互換性のため、未実装時は何もしない。 */
		default void setBackwardDown(boolean down) {
		}

		/** 旧FakeInput実装との互換性のため、未実装時は何もしない。 */
		default void setLeftDown(boolean down) {
		}

		/** 旧FakeInput実装との互換性のため、未実装時は何もしない。 */
		default void setRightDown(boolean down) {
		}

		void setSprintDown(boolean down);
	}

	public record Want(boolean attack, boolean forward, boolean backward, boolean left, boolean right, boolean sprint) {
		/** Existing callers using attack/forward/sprint keep their former semantics. */
		public Want(boolean attack, boolean forward, boolean sprint) {
			this(attack, forward, false, false, false, sprint);
		}

		public static Want none() {
			return new Want(false, false, false, false, false, false);
		}
	}

	private final HeldKeySlot attack = new HeldKeySlot();
	private final HeldKeySlot forward = new HeldKeySlot();
	private final HeldKeySlot backward = new HeldKeySlot();
	private final HeldKeySlot left = new HeldKeySlot();
	private final HeldKeySlot right = new HeldKeySlot();
	private final HeldKeySlot sprint = new HeldKeySlot();
	private boolean active;
	private String stopReason = "-";

	/** reason == null のときだけ保持。focused==falseでは物理入力を参照しない。 */
	public void update(Input input, Want want, String reason, boolean focused) {
		boolean shouldRun = reason == null;
		Want effective = want == null ? Want.none() : want;
		attack.apply(shouldRun && effective.attack(), focused && input.physicalAttackDown(), input::setAttackDown);
		forward.apply(shouldRun && effective.forward(), focused && input.physicalForwardDown(), input::setForwardDown);
		backward.apply(shouldRun && effective.backward(), focused && input.physicalBackwardDown(), input::setBackwardDown);
		left.apply(shouldRun && effective.left(), focused && input.physicalLeftDown(), input::setLeftDown);
		right.apply(shouldRun && effective.right(), focused && input.physicalRightDown(), input::setRightDown);
		sprint.apply(shouldRun && effective.sprint(), focused && input.physicalSprintDown(), input::setSprintDown);

		active = shouldRun;
		stopReason = reason == null ? "-" : reason;
	}

	public boolean isActive() {
		return active;
	}

	public boolean ownsAny() {
		return attack.isOwned() || forward.isOwned() || backward.isOwned()
				|| left.isOwned() || right.isOwned() || sprint.isOwned();
	}

	public String getStopReason() {
		return stopReason;
	}
}
