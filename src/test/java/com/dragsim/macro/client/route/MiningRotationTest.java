package com.dragsim.macro.client.route;

import com.dragsim.macro.client.core.MiningCameraSmoothing;
import com.dragsim.macro.client.core.MiningRotationController;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MiningRotationTest {
	private static final double SPEED_120 = 120.0;

	@AfterEach
	void cleanupCameraSmoothing() {
		MiningCameraSmoothing.invalidate();
	}

	@Test
	void linear120Reaches90In15TicksAnd180In30() {
		var r = new MiningRotationController();
		r.syncTo(0);
		double yaw = 0;
		for (int i = 1; i <= 15; i++) {
			yaw = r.update(90, SPEED_120);
			if (i < 15) {
				// 通常tickは6°ずつ。最終tickだけ残角。
				assertEquals(i * 6.0, yaw, 1e-9, "tick=" + i);
			}
		}
		assertEquals(90.0, yaw, 1e-9);

		r.syncTo(0);
		for (int i = 1; i <= 30; i++) {
			yaw = r.update(180, SPEED_120);
		}
		assertEquals(-180.0, yaw, 1e-9);
		// 収束後は静止し、逆回転しない。
		for (int i = 0; i < 10; i++) {
			assertEquals(-180.0, r.update(180, SPEED_120), 1e-9);
		}
	}

	@Test
	void residualOnlyStepDoesNotOvershoot() {
		var r = new MiningRotationController();
		r.syncTo(0);
		// 120 deg/s(6°/tick)で91°へ向かうと、16tick目は残角1°の小さいstep。
		double yaw = 0;
		for (int i = 0; i < 15; i++) {
			yaw = r.update(91, SPEED_120);
		}
		assertEquals(90.0, yaw, 1e-9);
		assertEquals(91.0, r.update(91, SPEED_120), 1e-9);
	}

	@Test
	void reverseTurnGoesShortestWay() {
		var r = new MiningRotationController();
		r.syncTo(90);
		assertEquals(84.0, r.update(0, SPEED_120), 1e-9);
	}

	@Test
	void wrapBoundaryPassesThrough181Equivalent() {
		var r = new MiningRotationController();
		r.syncTo(179);
		// 30 deg/s(1.5°/tick)なら中間角は180°付近を通り、0°へ逆走しない。
		double yaw = r.update(-179, 30);
		assertEquals(180.5, r.currentContinuous(), 1e-9);
		assertEquals(-179.5, yaw, 1e-9);
		yaw = r.update(-179, 30);
		assertEquals(181.0, r.currentContinuous(), 1e-9);
		assertEquals(-179.0, yaw, 1e-9);
	}

	@Test
	void targetChangeMidTurnKeepsLinearStep() {
		var r = new MiningRotationController();
		r.syncTo(0);
		double prev = 0;
		for (int i = 0; i < 5; i++) {
			prev = r.update(90, SPEED_120);
		}
		assertEquals(30.0, prev, 1e-9);
		double yaw = r.update(-90, SPEED_120);
		assertEquals(24.0, yaw, 1e-9);
		assertEquals(-6.0,
				MiningRotationController.angleError(yaw, prev), 1e-9);
	}

	@Test
	void speedRangeAndInvalidValues() {
		var r = new MiningRotationController();
		r.syncTo(0);
		// 下限30・上限240にclampされる。
		assertEquals(1.5, r.update(90, 0), 1e-9);
		r.syncTo(0);
		assertEquals(12.0, r.update(90, 9999), 1e-9);
		r.syncTo(0);
		assertEquals(6.0, r.update(90, Double.NaN), 1e-9);
	}

	@Test
	void stopAndRestartSyncsFromCurrentAngle() {
		var r = new MiningRotationController();
		r.syncTo(10);
		r.update(90, SPEED_120);
		r.reset();
		assertFalse(r.isSynced());
		r.syncTo(45);
		assertEquals(45.0, r.previousContinuous(), 1e-9);
		assertEquals(45.0, r.currentContinuous(), 1e-9);
		assertEquals(51.0, r.update(90, SPEED_120), 1e-9);
	}

	@Test
	void cameraLerpAtPartialTicks() {
		assertEquals(10.0, MiningCameraSmoothing.lerpAngle(10, 16, 0.0), 1e-9);
		assertEquals(13.0, MiningCameraSmoothing.lerpAngle(10, 16, 0.5), 1e-9);
		assertEquals(16.0, MiningCameraSmoothing.lerpAngle(10, 16, 1.0), 1e-9);
		// 範囲外はclamp。
		assertEquals(10.0, MiningCameraSmoothing.lerpAngle(10, 16, -0.5), 1e-9);
		assertEquals(16.0, MiningCameraSmoothing.lerpAngle(10, 16, 2.0), 1e-9);
		// 179→181相当の中間は180°(±180は同角)。
		assertEquals(180.0, Math.abs(MiningCameraSmoothing.lerpAngle(179, 181, 0.5)), 1e-9);
	}

	@Test
	void cameraResolveGatesOnSessionAndView() {
		MiningCameraSmoothing.invalidate();
		// snapshotなしではvanilla値を返す。
		assertEquals(30f, MiningCameraSmoothing.resolve(true, false, true, true, 0.5f, 30f), 1e-6);
		MiningCameraSmoothing.publish(10, 16);
		assertEquals(13f, MiningCameraSmoothing.resolve(true, false, true, true, 0.5f, 99f), 1e-6);
		// 乗車・他者視点・GUI・死亡・無効snapshotではvanillaへ戻す。
		assertEquals(99f, MiningCameraSmoothing.resolve(true, true, true, true, 0.5f, 99f), 1e-6);
		assertEquals(99f, MiningCameraSmoothing.resolve(false, false, true, true, 0.5f, 99f), 1e-6);
		assertEquals(99f, MiningCameraSmoothing.resolve(true, false, false, true, 0.5f, 99f), 1e-6);
		assertEquals(99f, MiningCameraSmoothing.resolve(true, false, true, false, 0.5f, 99f), 1e-6);
		MiningCameraSmoothing.invalidate();
		assertEquals(99f, MiningCameraSmoothing.resolve(true, false, true, true, 0.5f, 99f), 1e-6);
	}

	@Test
	void cameraReadsDoNotAdvanceTickState() {
		MiningCameraSmoothing.publish(10, 16);
		for (int i = 0; i < 200; i++) {
			MiningCameraSmoothing.resolve(true, false, true, true, 0.9f, 0f);
		}
		assertArrayEquals(new double[] {10, 16}, MiningCameraSmoothing.snapshotForTest(), 1e-9);
		assertTrue(MiningCameraSmoothing.isValid());
	}

	@Test
	void tickFixtureStatePathAdvancesOnceWhileHookAndRenderAdvanceZero() {
		// 状態更新経路: followerと旋回を1tick分だけ進める。
		var follower = new RouteFollower();
		follower.setRoute(java.util.List.of(
				new RouteNode(0, 64, 0), new RouteNode(10, 64, 0)));
		follower.join(1, 0, 64, 0);
		var rotation = new MiningRotationController();
		rotation.syncTo(0);
		// tick 1: 状態更新を1回。
		follower.tick(0.5, 64, 0);
		double yawAfterState = rotation.update(follower.desiredYaw(0.5, 0), SPEED_120);
		int targetAfterState = follower.getTargetIndex();
		// 同一tickのhotbarフック経路: 純粋な再適用のみ(follower.tick・rotation.updateを呼ばない)。
		var session = new RouteWalkerInputSession();
		var input = new FakeMiningInput();
		var want = new RouteWalkerInputSession.Want(false, true, true);
		session.update(input, want, null, false);
		session.update(input, want, null, false);
		// render経路の読取を複数回。
		MiningCameraSmoothing.publish(rotation.previousContinuous(), rotation.currentContinuous());
		for (int i = 0; i < 10; i++) {
			MiningCameraSmoothing.resolve(true, false, true, true, (float) (i / 10.0), 0f);
		}
		// hook・renderでは経路も旋回も進んでいない。
		assertEquals(targetAfterState, follower.getTargetIndex());
		assertEquals(yawAfterState, rotation.currentYaw(), 1e-9);
		assertArrayEquals(
				new double[] {rotation.previousContinuous(), rotation.currentContinuous()},
				MiningCameraSmoothing.snapshotForTest(), 1e-9);
	}

	@Test
	void settingsKeepSavedSpeedAndDefaultTo120() {
		var fresh = new RouteWalkerSettings();
		assertTrue(fresh.parse("{\"schemaVersion\":1}"));
		assertEquals(120.0, fresh.getTurnSpeedDps(), 1e-9);
		// 保存済み90は維持する(黙って上書きしない)。
		var old = new RouteWalkerSettings();
		assertTrue(old.parse(
				"{\"schemaVersion\":1,\"turnSpeedDps\":90,\"turnAccelerationDps2\":240,\"showRoute\":false}"));
		assertEquals(90.0, old.getTurnSpeedDps(), 1e-9);
		assertEquals(240.0, old.legacyAccelForTest(), 1e-9);
		assertFalse(old.isShowRoute());
		assertTrue(old.isDeviationCheck(), "missing setting in older JSON must default on");
		assertTrue(old.parse(
				"{\"schemaVersion\":1,\"turnSpeedDps\":90,\"deviationCheck\":false}"));
		assertFalse(old.isDeviationCheck());
		// 旧加速度は読めても旋回には使わない。reset相当の再読込は120へ戻す。
		assertTrue(old.parse("{\"schemaVersion\":1,\"turnSpeedDps\":120}"));
		assertEquals(120.0, old.getTurnSpeedDps(), 1e-9);
		// 壊れたデータは既定値へ。
		var broken = new RouteWalkerSettings();
		assertFalse(broken.parse("{\"schemaVersion\":999}"));
		assertEquals(120.0, broken.getTurnSpeedDps(), 1e-9);
		assertFalse(broken.parse("not json"));
	}

	@Test
	void cameraPitchIsOwnedOnlyByMiningBotSnapshot() {
		MiningCameraSmoothing.publishRoute(10, 16);
		assertEquals(42f, MiningCameraSmoothing.resolvePitch(
				true, false, true, true, 0.5f, 42f), 1e-6);
		MiningCameraSmoothing.publishMiningBot(10, 16, 20, 30);
		assertEquals(25f, MiningCameraSmoothing.resolvePitch(
				true, false, true, true, 0.5f, 42f), 1e-6);
		MiningCameraSmoothing.invalidate(MiningCameraSmoothing.Owner.ROUTE_WALKER);
		assertTrue(MiningCameraSmoothing.isValid(), "non-owner must not invalidate camera snapshot");
		MiningCameraSmoothing.invalidate(MiningCameraSmoothing.Owner.MINING_BOT);
		assertFalse(MiningCameraSmoothing.isValid());
	}

	@Test
	void screenConditionAllowsNullAndChatOnly() {
		assertTrue(RouteOverlay.screenAllowsDraw(false, false));
		assertTrue(RouteOverlay.screenAllowsDraw(true, true));
		assertFalse(RouteOverlay.screenAllowsDraw(true, false));
	}

	@Test
	void clipLineToRectHandlesCases() {
		// 完全に内側。
		assertArrayEquals(new double[] {10, 10, 50, 50},
				RouteOverlay.clipLineToRect(10, 10, 50, 50, 0, 0, 100, 100), 1e-9);
		// 横切る線分はclipされる。
		assertArrayEquals(new double[] {0, 50, 100, 50},
				RouteOverlay.clipLineToRect(-40, 50, 140, 50, 0, 0, 100, 100), 1e-9);
		// 完全に外側はnull。
		assertNull(RouteOverlay.clipLineToRect(-40, -40, -10, -10, 0, 0, 100, 100));
		// ゼロ長: 内側は点、外側はnull。
		assertArrayEquals(new double[] {5, 5, 5, 5},
				RouteOverlay.clipLineToRect(5, 5, 5, 5, 0, 0, 100, 100), 1e-9);
		assertNull(RouteOverlay.clipLineToRect(150, 150, 150, 150, 0, 0, 100, 100));
	}

	@Test
	void overlayEdgeListCoversLoopOnce() {
		assertTrue(RouteOverlay.edgeList(0).isEmpty());
		assertTrue(RouteOverlay.edgeList(1).isEmpty());
		List<int[]> two = RouteOverlay.edgeList(2);
		assertEquals(1, two.size());
		assertArrayEquals(new int[] {0, 1}, two.get(0));
		List<int[]> four = RouteOverlay.edgeList(4);
		assertEquals(4, four.size());
		assertArrayEquals(new int[] {3, 0}, four.get(3));
	}

	@Test
	void overlaySelectionKeepsNumbers() {
		RouteOverlay.RouteFollowerPositions pos =
				new RouteOverlay.RouteFollowerPositions() {
					@Override
					public int size() {
						return 3;
					}

					@Override
					public boolean inRange(int i) {
						return i != 1;
					}

					@Override
					public double distanceSq(int i) {
						return i;
					}
				};
		assertArrayEquals(new boolean[] {true, false, true},
				RouteOverlay.selectDrawn(pos, -1, false));
		// 上限超過時は目標を最優先し、番号は振り直さない。
		RouteOverlay.RouteFollowerPositions many =
				new RouteOverlay.RouteFollowerPositions() {
					@Override
					public int size() {
						return RouteOverlay.MAX_MARKERS + 10;
					}

					@Override
					public boolean inRange(int i) {
						return true;
					}

					@Override
					public double distanceSq(int i) {
						return (RouteOverlay.MAX_MARKERS + 10 - i);
					}
				};
		boolean[] culled = RouteOverlay.selectDrawn(many, 5, true);
		int count = 0;
		for (boolean b : culled) {
			if (b) {
				count++;
			}
		}
		assertEquals(RouteOverlay.MAX_MARKERS, count);
		assertTrue(culled[5]);
	}

	@Test
	void activeEdgeStartIdentifiesIncomingSegment() {
		assertEquals(3, RouteOverlay.activeEdgeStart(4, 0));
		assertEquals(0, RouteOverlay.activeEdgeStart(4, 1));
		assertEquals(0, RouteOverlay.activeEdgeStart(2, 1));
		assertEquals(1, RouteOverlay.activeEdgeStart(2, 0));
		assertEquals(-1, RouteOverlay.activeEdgeStart(1, 0));
		assertEquals(-1, RouteOverlay.activeEdgeStart(4, -1));
	}

	@Test
	void twoNodeReturnLegHighlightsAndOrientsTowardNodeZero() {
		// Forward leg (0 -> 1)
		int fwdStart = RouteOverlay.activeEdgeStart(2, 1);
		assertEquals(0, fwdStart);
		assertTrue(RouteOverlay.isActiveEdge(2, 0, 1, fwdStart, 1));
		assertEquals(new RouteOverlay.EdgeSegment(0, 1, true),
				RouteOverlay.resolveEdge(2, 0, 1, fwdStart, 1));

		// Return leg (1 -> 0): edgeList(2) only contains (0, 1), so it must still highlight
		// and orient from node 1 toward node 0 so chevrons travel in the walk direction.
		int retStart = RouteOverlay.activeEdgeStart(2, 0);
		assertEquals(1, retStart);
		assertTrue(RouteOverlay.isActiveEdge(2, 0, 1, retStart, 0));
		assertEquals(new RouteOverlay.EdgeSegment(1, 0, true),
				RouteOverlay.resolveEdge(2, 0, 1, retStart, 0));

		// Inactive overlay must not highlight.
		assertFalse(RouteOverlay.isActiveEdge(2, 0, 1, -1, 0));
		assertEquals(new RouteOverlay.EdgeSegment(0, 1, false),
				RouteOverlay.resolveEdge(2, 0, 1, -1, 0));

		// Larger loop only highlights the exact incoming edge.
		int fourStart = RouteOverlay.activeEdgeStart(4, 0);
		assertTrue(RouteOverlay.isActiveEdge(4, 3, 0, fourStart, 0));
		assertFalse(RouteOverlay.isActiveEdge(4, 0, 3, fourStart, 0));
		assertFalse(RouteOverlay.isActiveEdge(4, 0, 1, fourStart, 0));
	}

	@Test
	void clipLineToRectScratchHandlesNegativeSlopesAndVerticalLines() {
		double[] out = new double[4];
		assertTrue(RouteOverlay.clipLineToRect(150, 150, -50, -50, 0, 0, 100, 100, out));
		assertArrayEquals(new double[] {100, 100, 0, 0}, out, 1e-9);

		assertTrue(RouteOverlay.clipLineToRect(50, 140, 50, -40, 0, 0, 100, 100, out));
		assertArrayEquals(new double[] {50, 100, 50, 0}, out, 1e-9);

		assertFalse(RouteOverlay.clipLineToRect(-10, -40, -10, 140, 0, 0, 100, 100, out));
	}

	@Test
	void settingsSaveLoadRoundTripAndRollbackOnWriteFailure(@TempDir Path tempDir) throws Exception {
		Path file = tempDir.resolve("dragsimmacro-mining-settings.json");
		var writer = new RouteWalkerSettings(file);
		assertTrue(writer.load(), "missing settings file should load defaults cleanly");
		assertTrue(writer.setTurnSpeedDps(165.0));
		assertTrue(writer.setShowRoute(false));
		assertTrue(writer.setDeviationCheck(false));
		assertTrue(writer.setRouteMovementMode(RouteWalkerSettings.RouteMovementMode.WASD_ONLY));

		String raw = Files.readString(file, StandardCharsets.UTF_8);
		assertTrue(raw.contains("\"turnAccelerationDps2\""), "legacy key must remain persisted");
		assertTrue(raw.contains("\"routeMovementMode\": \"WASD_ONLY\""));

		var reader = new RouteWalkerSettings(file);
		assertTrue(reader.load());
		assertEquals(165.0, reader.getTurnSpeedDps(), 1e-9);
		assertFalse(reader.isShowRoute());
		assertFalse(reader.isDeviationCheck());
		assertTrue(reader.isWASDMovement());

		assertTrue(writer.resetTurnSpeed());
		assertEquals(RouteWalkerSettings.DEFAULT_TURN_SPEED_DPS, writer.getTurnSpeedDps(), 1e-9);

		// Inject an unwritable path (parent is a regular file) to verify rollback on every setter.
		Path blocker = tempDir.resolve("blocker");
		Files.writeString(blocker, "not-a-directory", StandardCharsets.UTF_8);
		var failing = new RouteWalkerSettings(blocker.resolve("settings.json"));
		assertFalse(failing.setTurnSpeedDps(180.0));
		assertEquals(RouteWalkerSettings.DEFAULT_TURN_SPEED_DPS, failing.getTurnSpeedDps(), 1e-9);
		assertFalse(failing.setShowRoute(false));
		assertTrue(failing.isShowRoute());
		assertFalse(failing.setDeviationCheck(false));
		assertTrue(failing.isDeviationCheck());
		assertFalse(failing.setRouteMovementMode(RouteWalkerSettings.RouteMovementMode.WASD_ONLY));
		assertEquals(RouteWalkerSettings.RouteMovementMode.AUTO_TURN, failing.getRouteMovementMode());
		assertFalse(failing.resetTurnSpeed());
	}

	@Test
	void settingsParseIsTolerantPerFieldAndNormalizesMovementMode() {
		var settings = new RouteWalkerSettings();
		// Case-insensitive and trimmed movement mode.
		assertTrue(settings.parse(
				"{\"schemaVersion\":1,\"routeMovementMode\":\"  wasd_only  \",\"turnSpeedDps\":150}"));
		assertTrue(settings.isWASDMovement());
		assertEquals(150.0, settings.getTurnSpeedDps(), 1e-9);

		assertTrue(settings.parse(
				"{\"schemaVersion\":1,\"routeMovementMode\":\"Auto_Turn\"}"));
		assertFalse(settings.isWASDMovement());

		// One corrupt field falls back to its own default without discarding other valid fields.
		assertTrue(settings.parse(
				"{\"schemaVersion\":1,\"turnSpeedDps\":\"fast\",\"showRoute\":\"nope\","
						+ "\"deviationCheck\":false,\"routeMovementMode\":\"BOGUS\",\"wasdMovement\":true}"));
		assertEquals(RouteWalkerSettings.DEFAULT_TURN_SPEED_DPS, settings.getTurnSpeedDps(), 1e-9);
		assertTrue(settings.isShowRoute(), "non-boolean showRoute must fall back to default true");
		assertFalse(settings.isDeviationCheck(), "valid deviationCheck must be preserved");
		assertTrue(settings.isWASDMovement(), "invalid routeMovementMode should fall back to legacy wasdMovement");

		// Invalid routeMovementMode without legacy flag falls back to default AUTO_TURN.
		assertTrue(settings.parse(
				"{\"schemaVersion\":1,\"turnSpeedDps\":95,\"routeMovementMode\":\"UNKNOWN\"}"));
		assertEquals(95.0, settings.getTurnSpeedDps(), 1e-9);
		assertEquals(RouteWalkerSettings.RouteMovementMode.AUTO_TURN, settings.getRouteMovementMode());
	}

	@Test
	void routeSafetyFailsClosedOnNullStateAndDetectsFall() {
		assertEquals(RouteSafety.Safety.UNLOADED,
				RouteSafety.evaluateSafety(null, List.of(new RouteNode(0, 64, 0)), 0.0));
		assertFalse(RouteSafety.isPassable(null, null));
		assertFalse(RouteSafety.isEndStoneBelow(null));

		List<RouteNode> route = List.of(new RouteNode(0, 64, 0), new RouteNode(5, 66, 0));
		assertFalse(RouteSafety.hasFallen(64.0, route));
		assertFalse(RouteSafety.hasFallen(62.5, route));
		assertTrue(RouteSafety.hasFallen(62.49, route));
		assertFalse(RouteSafety.hasFallen(0.0, List.of()));
	}

	private static final class FakeMiningInput implements RouteWalkerInputSession.Input {
		boolean attack;
		boolean forward;
		boolean sprint;

		@Override
		public boolean physicalAttackDown() {
			return false;
		}

		@Override
		public boolean physicalForwardDown() {
			return false;
		}

		@Override
		public boolean physicalSprintDown() {
			return false;
		}

		@Override
		public void setAttackDown(boolean down) {
			attack = down;
		}

		@Override
		public void setForwardDown(boolean down) {
			forward = down;
		}

		@Override
		public void setSprintDown(boolean down) {
			sprint = down;
		}
	}
}
