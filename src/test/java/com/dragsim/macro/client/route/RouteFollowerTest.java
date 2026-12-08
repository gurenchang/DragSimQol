package com.dragsim.macro.client.route;

import com.dragsim.macro.client.core.MiningRotationController;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class RouteFollowerTest {
	private static List<RouteNode> square() {
		return List.of(
				new RouteNode(0, 64, 0),
				new RouteNode(5, 64, 0),
				new RouteNode(5, 64, 5),
				new RouteNode(0, 64, 5));
	}

	@Test
	void twoNodeRouteShuttlesBackAndForth() {
		var f = new RouteFollower();
		f.setRoute(List.of(new RouteNode(0, 64, 0), new RouteNode(4, 64, 0)));
		assertEquals(0, f.selectJoinIndex(0.5, 64, 0));
		assertTrue(f.join(0, 0.5, 64, 0));
		// 到達圏内(0.6)なのでtickで次へ進む。
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(0.2, 64, 0));
		assertTrue(f.isJoined());
		assertEquals(1, f.getTargetIndex());
		// 反対側へ移動して到達。
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(3.8, 64, 0));
		assertEquals(0, f.getTargetIndex());
	}

	@Test
	void closedLoopKeepsOrderAndCountsLapOnlyAfterFullCircuit() {
		var f = new RouteFollower();
		f.setRoute(square());
		// 途中ノード(3番目付近)から開始。
		int join = f.selectJoinIndex(5, 64, 4.6);
		assertEquals(2, join);
		f.join(join, 5, 64, 4.6);
		f.tick(5, 64, 5); // join到達→次へ
		assertTrue(f.isJoined());
		assertEquals(0, f.getLaps());
		// N→1を一度通っただけでは1周に数えない。
		f.tick(0, 64, 5);
		f.tick(0, 64, 0);
		assertEquals(0, f.getLaps());
		f.tick(5, 64, 0);
		f.tick(5, 64, 5);
		assertEquals(1, f.getLaps());
	}

	@Test
	void crossingRouteDoesNotShortcutFutureNode() {
		// 交差する8の字ではなく、離れた2点の往復で順序保持を確認する。
		var f = new RouteFollower();
		f.setRoute(List.of(
				new RouteNode(0, 64, 0),
				new RouteNode(10, 64, 0),
				new RouteNode(0, 64, 0.4),
				new RouteNode(10, 64, 0.4)));
		f.join(0, -1.5, 64, 0); // within join radius and aligned toward node 0
		f.tick(0, 64, 0);
		assertEquals(1, f.getTargetIndex());
		// 将来ノード(0.4側)の近くにいてもtargetは1のまま(テレポート閾値を超えないよう歩進する)。
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(4.5, 64, 0.2));
		assertEquals(1, f.getTargetIndex());
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(9.0, 64, 0.35));
		assertEquals(1, f.getTargetIndex());
	}

	@Test
	void passThroughArrivalBetweenTicksCountsAsReached() {
		var f = new RouteFollower();
		f.setRoute(List.of(new RouteNode(0, 64, 0), new RouteNode(6, 64, 0)));
		f.join(1, 4.5, 64, 0);
		// 高速移動で到達範囲を通り抜ける。
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(6.8, 64, 0));
		assertEquals(0, f.getTargetIndex());
	}

	@Test
	void ninetyDegreeCornerRemainsInsideExistingDeviationGuard() {
		var f = new RouteFollower();
		f.setRoute(List.of(
				new RouteNode(0, 64, 0),
				new RouteNode(5, 64, 0),
				new RouteNode(5, 64, 5)));
		f.join(1, 5, 64, 0);
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(5, 64, 0));
		// A radius-2.7 curved turn at the corner stays below the 6-block
		// segment deviation guard while the target remains node 2.
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(6.9, 64, 0.8));
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(7.7, 64, 2.7));
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(7.7, 64, 5.0));
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(5.4, 64, 5.0));
		assertEquals(0, f.getTargetIndex());
	}

	@Test
	void deviationGuardUsesRelaxedHorizontalAndVerticalBounds() {
		var f = new RouteFollower();
		f.setRoute(List.of(new RouteNode(0, 64, 0), new RouteNode(10, 64, 0)));
		f.join(1, 5, 64, 0);
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(5, 67.9, 0));
		assertEquals(RouteFollower.AdvanceStop.DEVIATED, f.tick(5, 68.1, 0));

		f.join(1, 5, 64, 0);
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(5, 64, 5.9));
		assertEquals(RouteFollower.AdvanceStop.DEVIATED, f.tick(5, 64, 6.1));
	}

	@Test
	void disabledDeviationCheckStillAdvancesTargetsAndLaps() {
		var f = new RouteFollower();
		f.setRoute(List.of(new RouteNode(0, 64, 0), new RouteNode(4, 64, 0)));
		f.join(0, 0, 64, 0);
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(0, 64, 0, false));
		assertEquals(1, f.getTargetIndex());
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(2, 64, 5.5, false));
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(2, 64, 7.0, false));
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(2, 64, 5.5, false));
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(4, 64, 0, false));
		assertEquals(0, f.getTargetIndex());
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(2, 64, 5.5, false));
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(0, 64, 0, false));
		assertEquals(1, f.getLaps());
	}

	@Test
	void disabledDeviationCheckStillRejectsTeleport() {
		var f = new RouteFollower();
		f.setRoute(square());
		f.join(1, 5, 64, 0);
		f.tick(5, 64, 0, false);
		assertEquals(RouteFollower.AdvanceStop.TELEPORT, f.tick(50, 64, 50, false));
		assertEquals(2, f.getTargetIndex());
	}

	@Test
	void disabledDeviationCheckStillRejectsInvalidRoute() {
		var f = new RouteFollower();
		f.setRoute(List.of(new RouteNode(0, 64, 0)));
		assertEquals(RouteFollower.AdvanceStop.DEVIATED, f.tick(100, 64, 100, false));
	}

	@Test
	void controllerPolicyKeepsMovingThroughCornerAfterInitialJoin() {
		var f = new RouteFollower();
		f.setRoute(List.of(
				new RouteNode(0, 64, 0), new RouteNode(10, 64, 0),
				new RouteNode(10, 64, 10), new RouteNode(0, 64, 10)));
		f.join(0, -1.5, 64, 0); // within join radius, outside arrival radius
		assertFalse(f.isJoined());
		var rotation = new MiningRotationController();
		rotation.syncTo(0);
		boolean aligned = false;
		double x = -1.5, z = 0;
		int completedTicks = 0;
		boolean sawWalkingJoin = false;
		for (int tick = 0; tick < 1000; tick++) {
			assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(x, 64, z), "tick=" + tick);
			double yaw = rotation.update(f.desiredYaw(x, z), 120.0);
			double error = Math.abs(MiningRotationController.angleError(f.desiredYaw(x, z), yaw));
			if (aligned) {
				if (error > 20.0) aligned = false;
			} else if (error <= 15.0) aligned = true;
			boolean forward = RouteWalkerController.shouldHoldForward(f.isJoined(), aligned);
			if (forward && !f.isJoined()) sawWalkingJoin = true;
			if (forward) {
				boolean sprint = RouteWalkerController.shouldHoldSprint(f.isJoined(), !f.isJoined());
				double speed = sprint ? 0.28 : 0.215;
				x += -Math.sin(Math.toRadians(yaw)) * speed;
				z += Math.cos(Math.toRadians(yaw)) * speed;
			}
			completedTicks++;
		}
		assertTrue(f.isJoined());
		assertTrue(sawWalkingJoin, "initial 1.5-block join should walk while aligned");
		assertTrue(f.getLaps() >= 2, "expected multiple square laps, got " + f.getLaps());
		assertTrue(completedTicks > 0);
	}

	@Test
	void slowUturnStillTripsExistingDeviationGuard() {
		var f = new RouteFollower();
		f.setRoute(List.of(new RouteNode(0, 64, 0), new RouteNode(10, 64, 0)));
		f.join(0, 0, 64, 0);
		var rotation = new MiningRotationController();
		rotation.syncTo(-90);
		double x = 0, z = 0;
		boolean stopped = false;
		for (int tick = 0; tick < 1000; tick++) {
			var stop = f.tick(x, 64, z);
			if (stop == RouteFollower.AdvanceStop.DEVIATED) { stopped = true; break; }
			double yaw = rotation.update(f.desiredYaw(x, z), 30.0);
			if (RouteWalkerController.shouldHoldForward(f.isJoined(), true)) {
				x += -Math.sin(Math.toRadians(yaw)) * 0.28;
				z += Math.cos(Math.toRadians(yaw)) * 0.28;
			}
		}
		assertTrue(stopped, "180-degree slow turn must retain the deviation stop");
	}

	@Test
	void sameXzDifferentFloorIsNotArrival() {
		var f = new RouteFollower();
		f.setRoute(List.of(new RouteNode(0, 64, 0), new RouteNode(6, 64, 0)));
		f.join(1, 6, 62.5, 0); // 同じX/Zだが到達高さ(1.0)外・逸脱高さ(2.5)内
		assertEquals(RouteFollower.AdvanceStop.NONE, f.tick(6, 62.5, 0));
		assertEquals(1, f.getTargetIndex());
	}

	@Test
	void teleportDoesNotAdvanceNodes() {
		var f = new RouteFollower();
		f.setRoute(square());
		f.join(1, 5, 64, 0);
		f.tick(5, 64, 0);
		assertEquals(2, f.getTargetIndex());
		assertEquals(RouteFollower.AdvanceStop.TELEPORT, f.tick(50, 64, 50));
		assertEquals(2, f.getTargetIndex());
	}

	@Test
	void joinSelectionPrefersNearestAndLowestIndexOnTie() {
		var f = new RouteFollower();
		f.setRoute(List.of(new RouteNode(-1, 64, 0), new RouteNode(1, 64, 0)));
		assertEquals(0, f.selectJoinIndex(0, 64, 0));
		assertEquals(-1, f.selectJoinIndex(50, 64, 50));
		// 高さ差0.75超過は拒否。
		assertEquals(-1, f.selectJoinIndex(0, 66, 0));
	}

	@Test
	void yawDeltaWrapsAt180() {
		assertEquals(-20.0, RouteFollower.yawDelta(170, -170), 1e-9);
		assertEquals(20.0, RouteFollower.yawDelta(-170, 170), 1e-9);
		assertEquals(0.0, RouteFollower.yawDelta(180, -180), 1e-9);
	}

	@Test
	void stuckDetectedOnlyWhileForwardRequired() {
		var f = new RouteFollower();
		f.setRoute(square());
		// 停止中(旋回・待機)は呼ばない→誤判定しない。
		for (int i = 0; i < 100; i++) {
			assertFalse(f.updateStuck(0, 0, false));
		}
		// 前進要求中に動かなければ停止候補(初回はベースライン取得のため+1回)。
		boolean stuck = false;
		for (int i = 0; i <= RouteFollower.STUCK_WINDOW_TICKS; i++) {
			stuck = f.updateStuck(0, 0, true);
		}
		assertTrue(stuck);
		// 進んでいれば候補にならない。
		f.updateStuck(0, 0, true);
		boolean moving = false;
		for (int i = 0; i <= RouteFollower.STUCK_WINDOW_TICKS; i++) {
			moving = f.updateStuck(i * 0.05, 0, true);
		}
		assertFalse(moving);
	}

	@Test
	void storeRejectsDuplicatesAndInvalid() {
		var cur = new java.util.ArrayList<RouteNode>();
		assertNull(RouteStore.canAppend(cur, new RouteNode(0, 64, 0)));
		cur.add(new RouteNode(0, 64, 0));
		assertNotNull(RouteStore.canAppend(cur, new RouteNode(0.01, 64, 0.01)));
		assertNotNull(RouteStore.canAppend(cur,
				new RouteNode(Double.NaN, 64, 0)));
		cur.add(new RouteNode(5, 64, 0));
		// 末尾と先頭の重複は拒否。
		assertNotNull(RouteStore.canAppend(cur, new RouteNode(0, 64, 0)));
	}

	@Test
	void joinResetsStaleLapsSegmentsAndStuckState() {
		var f = new RouteFollower();
		f.setRoute(square());
		assertTrue(f.join(0, 0, 64, 0));
		// Complete one full lap.
		f.tick(0, 64, 0);
		f.tick(5, 64, 0);
		f.tick(5, 64, 5);
		f.tick(0, 64, 5);
		f.tick(0, 64, 0);
		assertTrue(f.isJoined());
		assertEquals(1, f.getLaps());

		// Accumulate stuck ticks right up to the threshold without triggering yet.
		for (int i = 0; i < RouteFollower.STUCK_WINDOW_TICKS; i++) {
			assertFalse(f.updateStuck(0, 0, true));
		}

		// Calling join() directly without reset() must wipe stale laps, join state, and stuck counters.
		assertTrue(f.join(1, 5, 64, 0));
		assertFalse(f.isJoined());
		assertEquals(0, f.getLaps());
		assertEquals(1, f.getTargetIndex());
		// Next stuck update establishes a fresh baseline rather than triggering immediately.
		assertFalse(f.updateStuck(5, 0, true));
		assertFalse(f.updateStuck(5, 0, true));

		// A fresh full circuit counts exactly 1 lap.
		f.tick(5, 64, 0);
		assertTrue(f.isJoined());
		assertEquals(0, f.getLaps());
		f.tick(5, 64, 5);
		f.tick(0, 64, 5);
		f.tick(0, 64, 0);
		f.tick(5, 64, 0);
		assertEquals(1, f.getLaps());
	}

	@Test
	void distanceToSegmentXZHandlesInteriorEndpointsAndDegenerateSegments() {
		assertEquals(3.0, RouteFollower.distanceToSegmentXZ(0, 0, 10, 0, 5, 3), 1e-9);
		assertEquals(5.0, RouteFollower.distanceToSegmentXZ(0, 0, 10, 0, -3, 4), 1e-9);
		assertEquals(5.0, RouteFollower.distanceToSegmentXZ(0, 0, 10, 0, 13, -4), 1e-9);
		assertEquals(5.0, RouteFollower.distanceToSegmentXZ(2, 2, 2, 2, 5, 6), 1e-9);
	}
}
