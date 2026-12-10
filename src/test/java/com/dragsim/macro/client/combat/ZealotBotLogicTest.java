package com.dragsim.macro.client.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dragsim.macro.client.combat.WeaponLoreParser.AbilityInfo;
import com.dragsim.macro.client.combat.WeaponLoreParser.ManaReading;
import com.dragsim.macro.client.combat.ZealotInputSession.MoveWant;
import com.dragsim.macro.client.combat.ZealotRoamer.Waypoint;
import com.dragsim.macro.client.combat.ZealotTarget.Candidate;
import com.dragsim.macro.client.combat.ZealotTargetSelector.Selection;
import com.dragsim.macro.client.combat.ZealotType.ParsedName;
import com.dragsim.macro.client.combat.ZealotWarpPlan.Action;
import com.dragsim.macro.client.core.RotationMath;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ZealotBotLogicTest {

	static Stream<Arguments> zealotNameCases() {
		return Stream.of(
				Arguments.of("§8[§7Lv55§8] §cZealot §a13,000§f/§a13,000§c❤", ZealotType.NORMAL, 13_000, 13_000),
				Arguments.of("[Lv55] Zealot 6,500/13,000", ZealotType.NORMAL, 6_500, 13_000),
				Arguments.of("§8[§7Lv100§8] §cZealot Bruiser §a65k§f/§a65k§c❤", ZealotType.BRUISER, 65_000, 65_000),
				Arguments.of("§8[§7Lv100§8] §dSpecial Zealot §a2,000§f/§a2,000§c❤", ZealotType.SPECIAL, 2_000, 2_000),
				Arguments.of("Special Zealot", ZealotType.SPECIAL, -1, -1),
				Arguments.of("[Lv45] Enderman 4,500/4,500", null, -1, -1),
				Arguments.of("[Lv55] Obsidian Defender 10,000/10,000", null, -1, -1),
				Arguments.of("[Lv55] Watcher 9,500/9,500", null, -1, -1),
				Arguments.of("[Lv85] Voidling Fanatic 750k/750k", null, -1, -1),
				Arguments.of("", null, -1, -1),
				Arguments.of(null, null, -1, -1));
	}

	@ParameterizedTest
	@MethodSource("zealotNameCases")
	void zealotTypeParserMatchesOnlyZealotsAndExtractsHp(String raw, ZealotType expected, int curHp, int maxHp) {
		assertEquals(expected, ZealotType.parse(raw));
		ParsedName details = ZealotType.parseDetails(raw);
		if (expected == null) {
			assertNull(details);
		} else {
			assertNotNull(details);
			assertEquals(expected, details.type());
			assertEquals(curHp, details.currentHp());
			assertEquals(maxHp, details.maxHp());
		}
	}

	@Test
	void weaponLoreParserReadsCooldownManaAndActionBar() {
		AbilityInfo fot = WeaponLoreParser.parseLore(List.of(
				"§6Ability: Bloom §e§lRIGHT CLICK",
				"§7Throws a bouncing rose hitting up to 3 mobs.",
				"§8Mana Cost: §340",
				"§8Cooldown: §a1s"));
		assertEquals(1_000L, fot.cooldownMs());
		assertEquals(40, fot.manaCost());

		AbilityInfo aote = WeaponLoreParser.parseLore(List.of(
				"§8Mana Cost: §350",
				"§8Cooldown: §a0.1s"));
		assertEquals(100L, aote.cooldownMs());
		assertEquals(50, aote.manaCost());

		AbilityInfo empty = WeaponLoreParser.parseLore(List.of("§7Just a sword"));
		assertEquals(-1L, empty.cooldownMs());
		assertEquals(-1, empty.manaCost());

		ManaReading mana = WeaponLoreParser.parseActionBarMana("§c1,420/1,420❤     §b✎ Mana 704/735");
		assertNotNull(mana);
		assertEquals(704, mana.current());
		assertEquals(735, mana.max());

		ManaReading big = WeaponLoreParser.parseActionBarMana("Mana 1,250/1,500");
		assertNotNull(big);
		assertEquals(1250, big.current());
		assertEquals(1500, big.max());

		assertNull(WeaponLoreParser.parseActionBarMana("No mana here"));
		assertNull(WeaponLoreParser.parseActionBarMana(null));
	}

	private static Candidate cand(int id, ZealotType type, double x, double z, double dist, double yaw, boolean los) {
		return new Candidate(id, type, x, 5.0, z, 6.6, dist, dist, yaw, 0.0, los, 1, 13_000, 13_000);
	}

	@Test
	void targetSelectorPrefersSpecialThenClustersWithStickinessAndIgnore() {
		ZealotTargetSelector sel = new ZealotTargetSelector();
		Candidate lone = cand(1, ZealotType.NORMAL, -6.0, 8.0, 10.0, 36.9, true);
		Candidate c1 = cand(2, ZealotType.NORMAL, 8.4, 11.2, 14.0, -36.9, true);
		Candidate c2 = cand(3, ZealotType.NORMAL, 11.4, 11.2, 16.0, -45.5, true);
		Candidate c3 = cand(4, ZealotType.NORMAL, 8.4, 14.2, 16.5, -30.6, true);

		Selection s1 = sel.select(List.of(lone, c1, c2, c3), 0.0, -1, 19.0, 8.5, 1_000L);
		assertNotNull(s1.target());
		assertEquals(2, s1.target().entityId(), "triple cluster should beat lone closer mob");
		assertEquals(3, s1.target().clusterSize());

		Candidate special = cand(9, ZealotType.SPECIAL, 0, 28, 28.0, 0.0, true);
		Selection s2 = sel.select(List.of(lone, c1, c2, c3, special), 0.0, 2, 19.0, 8.5, 1_100L);
		assertEquals(9, s2.target().entityId());

		Candidate left = cand(10, ZealotType.NORMAL, -5, 10, 11.2, -26.0, true);
		Candidate right = cand(11, ZealotType.NORMAL, 5, 10, 11.2, 26.0, true);
		assertEquals(11, sel.select(List.of(left, right), 0.0, 11, 19.0, 8.5, 1_200L).target().entityId());

		sel.ignore(11, 1_200L, 1_000L);
		assertEquals(10, sel.select(List.of(left, right), 0.0, 11, 19.0, 8.5, 1_500L).target().entityId());
		assertFalse(sel.isIgnored(11, 2_200L));
	}

	@Test
	void aimHeightFractionSpreadsAcrossTorsoWithoutFlatZeroBias() {
		Set<Long> distinct = new HashSet<>();
		for (int id = 1000; id < 1030; id++) {
			double frac = ZealotTarget.aimHeightFraction(id);
			assertTrue(frac >= 0.42 && frac <= 0.72, "fraction must stay on torso: " + frac);
			distinct.add(Math.round(frac * 1000));
		}
		assertTrue(distinct.size() > 15, "per-entity aim heights must vary to avoid 0.0° pitch spike");
	}

	@Test
	void roamerTracksNestAndBruiserRingsAndReturnsNullOutsideArena() {
		ZealotRoamer roamer = new ZealotRoamer();
		Waypoint w1 = roamer.currentWaypoint(-638.0, 5.0, -262.0, 15.0, false);
		assertNotNull(w1);
		Waypoint w2 = roamer.currentWaypoint(w1.x(), w1.y(), w1.z(), 15.0, false);
		assertNotEquals(w1, w2);

		Waypoint bruiser = roamer.currentWaypoint(-670.0, -10.0, -270.0, 0.0, true);
		assertNotNull(bruiser);
		assertEquals(-10.0, bruiser.y(), 1e-6);

		// Outside known End arenas returns null rather than walking endlessly
		roamer.reset();
		assertNull(roamer.currentWaypoint(0.0, 64.0, 0.0, 0.0, false));
	}

	static Stream<Arguments> wasdCases() {
		return Stream.of(
				Arguments.of(0.0, 0.0, false, true, false, false, false, true),
				Arguments.of(90.0, 0.0, false, false, false, false, true, false),
				Arguments.of(-90.0, 0.0, false, false, false, true, false, false),
				Arguments.of(180.0, 0.0, false, false, true, false, false, false),
				Arguments.of(45.0, 0.0, true, true, false, false, true, true),
				Arguments.of(-45.0, 0.0, false, true, false, true, false, true));
	}

	@ParameterizedTest
	@MethodSource("wasdCases")
	void wasdProjectionMapsHeadingsAndGatesSprintOnForward(
			double desired, double camera, boolean jump,
			boolean fwd, boolean back, boolean left, boolean right, boolean sprint) {
		MoveWant w = ZealotSteering.wasdForHeading(desired, camera, jump);
		assertEquals(new MoveWant(fwd, back, left, right, sprint, jump), w);
	}

	@Test
	void aimConvergesSmoothlyAcrossWrapAndResyncsOnServerRotation() {
		ZealotAim aim = new ZealotAim();
		aim.syncTo(170.0, 0.0);
		double maxStep = 0.0;
		for (int i = 0; i < 40; i++) {
			aim.step(-170.0, 70.0, 220.0, false);
			double stepYaw = Math.abs(RotationMath.yawDelta(aim.yaw(), aim.prevYaw()));
			maxStep = Math.max(maxStep, stepYaw);
			// Must stay well-bounded without wrapping backwards through 0°
			assertTrue(Math.abs(RotationMath.yawDelta(aim.yaw(), 180.0)) <= 15.0,
					"must turn shortest way across ±180°, got " + aim.yaw());
		}
		assertTrue(maxStep > 1.0, "must actually move across ticks");
		assertTrue(Math.abs(RotationMath.yawDelta(-170.0, aim.yaw())) < 1.0, "yaw should settle on -170");
		assertEquals(ZealotAim.MAX_PITCH, aim.pitch(), 1.0, "target pitch should clamp to MAX_PITCH (+55°)");

		// Simulate server forcing a +90° rotation: syncIfExternalChange re-syncs instead of snapping back
		double delta = aim.syncIfExternalChange(-80.0, 10.0);
		assertTrue(delta > 80.0);
		assertEquals(-80.0, aim.yaw(), 1e-6);
		assertEquals(10.0, aim.pitch(), 1e-6);
	}

	@Test
	void warpPlanExecutesOnExactTickCountsAndAbortsCleanlyWhenUnsafe() {
		ZealotWarpPlan plan = new ZealotWarpPlan(new Random(42L));
		plan.startWithDelay(2, 45.0, 4.0, 2);

		// Tick 1 (switch just happened): waits (remaining 2->1)
		assertEquals(Action.WAIT, plan.tick(true, true));
		// Tick 2: exact 2 ticks after switch -> CLICK_WARP #1
		assertEquals(Action.CLICK_WARP, plan.tick(true, true));

		// Count ticks until CLICK_WARP #2: must lie in [MIN_CHAIN_TICKS, MAX_CHAIN_TICKS]
		int chainGap = 0;
		Action next;
		do {
			chainGap++;
			next = plan.tick(true, true);
		} while (next == Action.WAIT && chainGap < 20);
		assertEquals(Action.CLICK_WARP, next);
		assertTrue(chainGap >= ZealotWarpPlan.MIN_CHAIN_TICKS && chainGap <= ZealotWarpPlan.MAX_CHAIN_TICKS,
				"chained warp gap was " + chainGap);

		// Count ticks until RETURN_WEAPON_SLOT: must lie in [MIN_RETURN_TICKS, MAX_RETURN_TICKS]
		int returnGap = 0;
		do {
			returnGap++;
			next = plan.tick(true, true);
		} while (next == Action.WAIT && returnGap < 20);
		assertEquals(Action.RETURN_WEAPON_SLOT, next);
		assertTrue(returnGap >= ZealotWarpPlan.MIN_RETURN_TICKS && returnGap <= ZealotWarpPlan.MAX_RETURN_TICKS,
				"return delay was " + returnGap);
		assertFalse(plan.isActive());

		// Unsafe path aborts remaining clicks and returns weapon slot without clicking
		plan.startWithDelay(3, 0.0, 3.0, 1);
		assertEquals(Action.WAIT, plan.tick(true, false)); // aborted -> entered return wait
		int abortReturn = 0;
		do {
			abortReturn++;
			next = plan.tick(true, false);
		} while (next == Action.WAIT && abortReturn < 20);
		assertEquals(Action.RETURN_WEAPON_SLOT, next);
	}

	@Test
	void statsTracksWarmupRateSummoningEyesAndDuration() {
		ZealotStats stats = new ZealotStats();
		stats.start(1_000L);
		stats.recordKill();
		stats.recordKill();
		assertEquals(-1.0, stats.killsPerMinute(5_000L), 1e-9, "warmup < 10s returns -1");
		assertEquals(2.0, stats.killsPerMinute(61_000L), 1e-6);

		assertTrue(stats.onChatMessage("§6§lRARE DROP! §5(Summoning Eye)"));
		assertFalse(stats.onChatMessage("Normal chat message"));
		assertEquals(1, stats.eyes());
		assertEquals("1:05", ZealotStats.duration(65_000L));
		assertEquals("1:01:05", ZealotStats.duration(3_665_000L));
	}

	static Stream<Arguments> specialMeleeCases() {
		return Stream.of(
				Arguments.of(ZealotType.SPECIAL, 3.0, true, true, 15.0, 1_000L, 900L, true),
				Arguments.of(ZealotType.SPECIAL, 3.5, true, false, 6.0, 1_000L, 1_000L, true),
				Arguments.of(ZealotType.SPECIAL, 3.5, true, false, 20.0, 1_000L, 900L, false),
				Arguments.of(ZealotType.SPECIAL, 5.0, true, false, 1.0, 1_000L, 900L, false),
				Arguments.of(ZealotType.SPECIAL, 3.0, false, true, 1.0, 1_000L, 900L, false),
				Arguments.of(ZealotType.SPECIAL, 3.0, true, true, 1.0, 800L, 900L, false),
				Arguments.of(ZealotType.NORMAL, 2.5, true, true, 0.0, 1_000L, 900L, false),
				Arguments.of(ZealotType.BRUISER, 2.5, true, true, 0.0, 1_000L, 900L, false));
	}

	@ParameterizedTest
	@MethodSource("specialMeleeCases")
	void specialZealotTriggersLeftClickMeleeInReach(ZealotType type, double dist, boolean los,
			boolean crosshairOnTarget, double angErr, long now, long readyAt, boolean expected) {
		Candidate c = cand(7, type, 0, dist, dist, 0.0, los);
		assertEquals(expected, ZealotController.canSpecialMelee(c, crosshairOnTarget, angErr, now, readyAt));
		assertTrue(ZealotController.approachStopDistance(ZealotType.SPECIAL)
				< ZealotController.approachStopDistance(ZealotType.NORMAL));
	}

	@Test
	void whiskerOrderingRespectsCommittedBypassSide() {
		double[] rightFirst = ZealotSteering.whiskerOffsets(1);
		assertTrue(rightFirst[0] > 0 && rightFirst[1] > 0 && rightFirst[2] > 0 && rightFirst[3] > 0);
		assertTrue(rightFirst[4] < 0);

		double[] leftFirst = ZealotSteering.whiskerOffsets(-1);
		assertTrue(leftFirst[0] < 0 && leftFirst[1] < 0 && leftFirst[2] < 0 && leftFirst[3] < 0);
		assertTrue(leftFirst[4] > 0);

		double[] neutral = ZealotSteering.whiskerOffsets(0);
		assertEquals(-neutral[0], neutral[1], 1e-9);
	}

	@Test
	void stuckDetectorCatchesWallPacingIgnoresAirborneAndAbandonsUndamagedAbilityOnly() {
		assertTrue(ZealotController.isStuck(0.55, 850L, 0, true));
		assertFalse(ZealotController.isStuck(0.55, 1_100L, 0, false),
				"time-based stuck must NOT trigger mid-air during a 1.1s Jump Boost leap");
		assertTrue(ZealotController.isStuck(0.40, 400L, 8, true));
		assertFalse(ZealotController.isStuck(2.50, 850L, 10, true));
		assertFalse(ZealotController.isStuck(0.40, 300L, 2, true));

		// Ability mode abandons Normal/Bruiser only after 4 undamaged casts; damaged & Special are kept
		assertFalse(ZealotController.shouldAbandonUnkillable(ZealotType.NORMAL, 2, false, 2_000L, 1_000L));
		assertFalse(ZealotController.shouldAbandonUnkillable(ZealotType.NORMAL, 4, false, 1_400L, 1_000L));
		assertTrue(ZealotController.shouldAbandonUnkillable(ZealotType.NORMAL, 4, false, 1_700L, 1_000L));
		assertFalse(ZealotController.shouldAbandonUnkillable(ZealotType.NORMAL, 4, true, 1_700L, 1_000L));
		assertTrue(ZealotController.shouldAbandonUnkillable(ZealotType.BRUISER, 4, false, 1_700L, 1_000L));
		assertFalse(ZealotController.shouldAbandonUnkillable(ZealotType.SPECIAL, 5, false, 5_000L, 1_000L));
	}

	@Test
	void meleeWeaveClosesDuringCooldownAndStrikesBruisersInReach() {
		Candidate bruiserClose = cand(21, ZealotType.BRUISER, 0, 3.2, 3.2, 0.0, true);
		assertTrue(ZealotController.canMeleeAttack(bruiserClose, false, 8.0, true, 1_000L, 900L));
		assertFalse(ZealotController.canMeleeAttack(bruiserClose, false, 8.0, false, 1_000L, 900L));
		assertTrue(ZealotController.canMeleeAttack(bruiserClose, true, 25.0, true, 1_000L, 900L));

		// Closes to 2.6m when melee weave is ON, on cooldown, and within 6.5m; stays 9.5m otherwise
		assertEquals(2.6, ZealotController.approachStopDistance(ZealotType.BRUISER, true, true, 5.0), 1e-6);
		assertEquals(9.5, ZealotController.approachStopDistance(ZealotType.BRUISER, true, false, 5.0), 1e-6);
		assertEquals(9.5, ZealotController.approachStopDistance(ZealotType.BRUISER, true, true, 12.0), 1e-6);
		assertEquals(9.5, ZealotController.approachStopDistance(ZealotType.BRUISER, false, true, 5.0), 1e-6);
		assertEquals(2.2, ZealotController.approachStopDistance(ZealotType.SPECIAL, false, false, 5.0), 1e-6);
	}

	@Test
	void aimUnclampedVerticalPitchReachesStraightUpForWaterRescue() {
		ZealotAim aim = new ZealotAim();
		aim.syncTo(0.0, 0.0);
		for (int i = 0; i < 35; i++) {
			aim.step(0.0, -84.0, 280.0, false, -89.0, 89.0);
		}
		assertEquals(-84.0, aim.pitch(), 1.2, "unclamped water-rescue pitch must reach -84°");
	}

	@Test
	void waterEscapeHandlesOverhangBreakoutAndTwoStageUpThenHorizontalWarp() {
		ZealotWaterEscape escape = new ZealotWaterEscape(new Random(7L));
		ZealotPathfinder.Point shore = new ZealotPathfinder.Point(-684.5, -13.0, -286.5, true);
		ZealotPathfinder.Point openSky = new ZealotPathfinder.Point(-676.5, -14.0, -282.5, false);
		ZealotPathfinder.WarpPreview horizPlan = new ZealotPathfinder.WarpPreview(
				-676.5, -6.5, -282.5, -684.0, -13.0, -286.0, 118.0, 14.0, 9.0);

		// 1. Pinned under rock overhang (overheadClear=0): enters ESCAPE_OVERHANG with holdJump=false!
		ZealotWaterEscape.Output o1 = escape.tick(new ZealotWaterEscape.Inputs(
				true, false, -678.5, -15.8, -282.7, 180.0, -8.0,
				0, true, false, shore, openSky, -84.0, 0.0, null, 1_000L));
		assertEquals(ZealotWaterEscape.Phase.ESCAPE_OVERHANG, o1.phase());
		assertFalse(o1.holdJump(), "must release Jump when head is pinned directly under ceiling");
		assertTrue(o1.moveActive());

		// 2. Brief 1-tick water bob (inWater=false, onDryGround=false) must NOT exit water escape
		ZealotWaterEscape.Output bob = escape.tick(new ZealotWaterEscape.Inputs(
				false, false, -677.5, -14.1, -282.5, 118.0, -8.0,
				8, true, false, shore, null, -84.0, 9.0, null, 1_100L));
		assertEquals(ZealotWaterEscape.Phase.SWIM_OUT, bob.phase());
		assertFalse(bob.finished());

		// 3. After deep-pool grace (350 ms) in open water -> transitions to Stage 1 WARP_UP_AIM + Slot 2
		ZealotWaterEscape.Output startUp = escape.tick(new ZealotWaterEscape.Inputs(
				true, false, -676.5, -14.2, -282.5, 118.0, -8.0,
				8, true, false, shore, null, -84.0, 9.0, null, 1_450L));
		assertEquals(ZealotWaterEscape.Phase.WARP_UP_AIM, startUp.phase());
		assertEquals(ZealotWaterEscape.Action.SELECT_WARP_SLOT, startUp.action());
		assertTrue(startUp.unclampedPitch());
		assertTrue(startUp.aimPitch() >= -86.0 && startUp.aimPitch() <= -72.0,
				"randomized up pitch should lie in [-86, -72], got " + startUp.aimPitch());

		// 3b. Regression for slot 2->1->2 bounce: sinking under overhang mid-WARP_UP_AIM keeps Slot 2 held
		// and transitions to ESCAPE_OVERHANG instead of aborting to Slot 1 while still underwater!
		ZealotWaterEscape.Output sank = escape.tick(new ZealotWaterEscape.Inputs(
				true, false, -668.5, -16.7, -278.5, startUp.aimYaw(), startUp.aimPitch(),
				0, true, true, shore, openSky, -84.0, 0.5, null, 1_500L));
		assertEquals(ZealotWaterEscape.Phase.ESCAPE_OVERHANG, sank.phase());
		assertEquals(ZealotWaterEscape.Action.NONE, sank.action());
		assertTrue(escape.shouldKeepWarpSlot(), "must keep Slot 2 selected while swimming out from overhang");
		assertFalse(sank.finished(), "must never declare WATER_ESCAPE done while still underwater");

		// Re-emerging into open water immediately resumes WARP_UP_AIM without re-selecting Slot 2
		ZealotWaterEscape.Output resumeUp = escape.tick(new ZealotWaterEscape.Inputs(
				true, false, -676.5, -14.2, -282.5, startUp.aimYaw(), startUp.aimPitch(),
				8, true, true, shore, null, -84.0, 9.0, null, 1_550L));
		assertEquals(ZealotWaterEscape.Phase.WARP_UP_AIM, resumeUp.phase());
		assertEquals(ZealotWaterEscape.Action.NONE, resumeUp.action());

		// 4. Holding Slot 2 & aimed straight up -> fires CLICK_WARP_UP within 1..3 ticks
		ZealotWaterEscape.Action upAction = ZealotWaterEscape.Action.NONE;
		long t = 1_600L;
		for (int i = 0; i < 6 && upAction != ZealotWaterEscape.Action.CLICK_WARP_UP; i++, t += 50L) {
			ZealotWaterEscape.Output out = escape.tick(new ZealotWaterEscape.Inputs(
					true, false, -676.5, -14.2, -282.5, resumeUp.aimYaw(), resumeUp.aimPitch(),
					8, true, true, shore, null, -84.0, 9.0, null, t));
			upAction = out.action();
		}
		assertEquals(ZealotWaterEscape.Action.CLICK_WARP_UP, upAction);
		assertEquals(ZealotWaterEscape.Phase.WARP_UP_WAIT, escape.phase());

		// 5. Server TP lifts player +7.7 blocks (-14.2 -> -6.5) -> immediately transitions to Stage 2 WARP_HORIZ_AIM!
		ZealotWaterEscape.Output afterUp = escape.tick(new ZealotWaterEscape.Inputs(
				false, false, -676.5, -6.5, -282.5, resumeUp.aimYaw(), resumeUp.aimPitch(),
				5, true, true, shore, null, -84.0, 5.0, horizPlan, t + 50L));
		assertEquals(ZealotWaterEscape.Phase.WARP_HORIZ_AIM, afterUp.phase());
		assertEquals(ZealotWaterEscape.Action.NONE, afterUp.action(), "must wait randomized 3..6 tick gap before 2nd click");

		// 6. Camera pitches down to horizPlan (118°, +14°) -> fires CLICK_WARP_HORIZ within 3..6 ticks
		ZealotWaterEscape.Action horizAction = ZealotWaterEscape.Action.NONE;
		for (int i = 0; i < 8 && horizAction != ZealotWaterEscape.Action.CLICK_WARP_HORIZ; i++, t += 50L) {
			ZealotWaterEscape.Output out = escape.tick(new ZealotWaterEscape.Inputs(
					false, false, -676.5, -7.2, -282.5, 118.0, 14.0,
					5, true, true, shore, null, -84.0, 5.0, horizPlan, t + 100L));
			horizAction = out.action();
		}
		assertEquals(ZealotWaterEscape.Action.CLICK_WARP_HORIZ, horizAction);
		assertEquals(ZealotWaterEscape.Phase.WARP_RETURN, escape.phase());

		// 7. Humanized return delay -> RETURN_WEAPON_SLOT and finished=true
		ZealotWaterEscape.Action retAction = ZealotWaterEscape.Action.NONE;
		boolean finished = false;
		for (int i = 0; i < 10 && !finished; i++, t += 50L) {
			ZealotWaterEscape.Output out = escape.tick(new ZealotWaterEscape.Inputs(
					false, true, -684.0, -13.0, -286.0, 118.0, 14.0,
					9, true, true, shore, null, -84.0, 9.0, null, t + 150L));
			retAction = out.action();
			finished = out.finished();
		}
		assertEquals(ZealotWaterEscape.Action.RETURN_WEAPON_SLOT, retAction);
		assertTrue(finished);
		assertFalse(escape.isActive());

		// 8. Shallow 1-block bank exits cleanly on dry ground without wasting a warp
		ZealotWaterEscape shallow = new ZealotWaterEscape(new Random(9L));
		ZealotPathfinder.Point lowShore = new ZealotPathfinder.Point(2.5, 5.0, 0.5, true);
		ZealotWaterEscape.Output s1 = shallow.tick(new ZealotWaterEscape.Inputs(
				true, false, 0.5, 4.1, 0.5, 0.0, 0.0, 8, true, false, lowShore, null, -84.0, 9.0, null, 2_000L));
		assertEquals(ZealotWaterEscape.Phase.SWIM_OUT, s1.phase());
		assertEquals(ZealotWaterEscape.Action.NONE, s1.action());
		ZealotWaterEscape.Output s2 = shallow.tick(new ZealotWaterEscape.Inputs(
				false, true, 2.5, 5.0, 0.5, 0.0, 0.0, 8, true, false, lowShore, null, -84.0, 9.0, null, 2_300L));
		assertTrue(s2.finished());
		assertFalse(shallow.isActive());
	}

	@Test
	void deathBowDetectionAndWeaponModeResolution() {
		assertTrue(WeaponLoreParser.isShortbow("§6Spiritual Death Bow",
				List.of("§7Arrows bounce to up to §a8 §7nearby enemies", "Shortbow: Instantly shoots!"), true));
		assertTrue(WeaponLoreParser.isShortbow("Juju Shortbow", List.of(), true));
		assertFalse(WeaponLoreParser.isShortbow("§6Flower of Truth",
				List.of("§6Ability: Bloom §e§lRIGHT CLICK", "§8Cooldown: §a1s"), false));
		assertFalse(WeaponLoreParser.isShortbow("§6Runaan's Bow",
				List.of("§7Fully drawn shots fire 3 arrows!"), true));

		assertTrue(ZealotController.resolveShortbowMode(ZealotWeaponMode.AUTO, true));
		assertFalse(ZealotController.resolveShortbowMode(ZealotWeaponMode.AUTO, false));
		assertTrue(ZealotController.resolveShortbowMode(ZealotWeaponMode.DEATH_BOW, false));
		assertFalse(ZealotController.resolveShortbowMode(ZealotWeaponMode.ABILITY, true));

		assertEquals(ZealotWeaponMode.DEATH_BOW, ZealotWeaponMode.fromConfig("deathbow"));
		assertEquals(ZealotWeaponMode.DEATH_BOW, ZealotWeaponMode.fromLabel("Death Bow"));
		assertEquals(ZealotWeaponMode.ABILITY, ZealotWeaponMode.fromConfig("fot"));
		assertEquals(ZealotWeaponMode.AUTO, ZealotWeaponMode.fromConfig("unknown"));
	}

	@Test
	void arrowBallisticsCompensatesGravityLeadsMovingTargetAndScalesTolerance() {
		// Flat shots at 10 m, 20 m, 30 m must aim increasingly upward (negative pitch) and hit within 0.05 m
		ZealotBallistics.AimSolution s10 = ZealotBallistics.solveArrowAim(0, 1.62, 0, 0, 1.62, 10.0, 0, 0);
		ZealotBallistics.AimSolution s20 = ZealotBallistics.solveArrowAim(0, 1.62, 0, 0, 1.62, 20.0, 0, 0);
		ZealotBallistics.AimSolution s30 = ZealotBallistics.solveArrowAim(0, 1.62, 0, 0, 1.62, 30.0, 0, 0);
		assertTrue(s10.pitchDeg() < -1.0 && s20.pitchDeg() < s10.pitchDeg() && s30.pitchDeg() < s20.pitchDeg(),
				"gravity drop pitch compensation must grow with distance: " + s10.pitchDeg() + ", " + s20.pitchDeg() + ", " + s30.pitchDeg());
		assertEquals(0.0, ZealotBallistics.simulateToHoriz(Math.toRadians(-s30.pitchDeg()), 30.0)[0], 0.05,
				"simulated arrow must hit exact target height at 30 m");

		// Moving target laterally (+X) at 20 m -> predicted leadX shifts ahead of current X
		ZealotBallistics.AimSolution lead = ZealotBallistics.solveArrowAim(0, 1.62, 0, 0, 1.62, 20.0, 0.25, 0.0);
		assertTrue(lead.leadX() > 1.0 && lead.leadX() < 2.2, "expected lateral lead ~1.3m, got " + lead.leadX());

		// Distance-scaled hitbox tolerances tighten with range, with pitch taller than yaw for 2.9m Endermen
		double yawClose = ZealotBallistics.bowYawToleranceDeg(8.0, 7.0);
		double yawFar = ZealotBallistics.bowYawToleranceDeg(30.0, 7.0);
		double pitchFar = ZealotBallistics.bowPitchToleranceDeg(30.0, 7.0);
		assertTrue(yawFar < yawClose && yawFar <= 2.2, "far yaw tolerance must tighten: " + yawFar);
		assertTrue(pitchFar > yawFar, "Enderman pitch tolerance must exceed yaw tolerance");
	}

	@Test
	void deathBowSelectorPrioritizesDenseEightBounceClustersAndShortbowCombatRules() {
		ZealotTargetSelector sel = new ZealotTargetSelector();
		// Closer pair (2 mobs at 12m) vs dense 6-mob Bruiser pack at 22m
		Candidate pair1 = cand(1, ZealotType.BRUISER, -12.0, 0.0, 12.0, 90.0, true);
		Candidate pair2 = cand(2, ZealotType.BRUISER, -13.0, 2.0, 13.2, 90.0, true);
		Candidate pack1 = cand(10, ZealotType.BRUISER, 22.0, 0.0, 22.0, -90.0, true);
		Candidate pack2 = cand(11, ZealotType.BRUISER, 23.0, 2.0, 23.1, -90.0, true);
		Candidate pack3 = cand(12, ZealotType.BRUISER, 21.0, -2.0, 21.1, -90.0, true);
		Candidate pack4 = cand(13, ZealotType.BRUISER, 24.0, -1.0, 24.0, -90.0, true);
		Candidate pack5 = cand(14, ZealotType.BRUISER, 22.5, 3.0, 22.7, -90.0, true);
		Candidate pack6 = cand(15, ZealotType.BRUISER, 20.5, 1.5, 20.6, -90.0, true);

		Selection bowSel = sel.select(
				List.of(pair1, pair2, pack1, pack2, pack3, pack4, pack5, pack6),
				0.0, -1, 32.0, 10.5, ZealotTargetSelector.DEATH_BOW_MAX_BOUNCE_CLUSTER, 1_000L);
		assertNotNull(bowSel.target());
		assertTrue(bowSel.target().entityId() >= 10, "Death Bow must prefer 6-mob pack at 22m over 2-mob pair at 12m");
		assertEquals(6, bowSel.target().clusterSize());

		// Approach stop distances & shortbow unkillable (never false-triggers on DragSim 100%-until-death HP)
		assertEquals(14.0, ZealotController.approachStopDistance(ZealotType.BRUISER, true, true, 5.0, true), 1e-6);
		assertEquals(6.0, ZealotController.approachStopDistance(ZealotType.SPECIAL, false, false, 10.0, true), 1e-6);
		assertFalse(ZealotController.shouldAbandonUnkillable(ZealotType.BRUISER, 5, false, true, 2_500L, 1_000L, 2_300L));
		assertFalse(ZealotController.shouldAbandonUnkillable(ZealotType.SPECIAL, 10, false, true, 5_000L, 1_000L, 4_800L));

		// Soft deprioritization switches away to another shootable pack without hard-ignoring
		sel.softDeprioritize(bowSel.target().entityId(), 1_000L, 650L);
		Selection nextSel = sel.select(
				List.of(pair1, pair2, pack1),
				0.0, pack1.entityId(), 32.0, 10.5, ZealotTargetSelector.DEATH_BOW_MAX_BOUNCE_CLUSTER, 1_100L);
		assertNotNull(nextSel.target());
		assertTrue(nextSel.target().entityId() <= 2, "must switch to other live pack while pack1 is soft-deprioritized");
		// When pack1 is the ONLY candidate, softDeprioritize still selects it (never idles)
		Selection soloSel = sel.select(List.of(pack1), 0.0, pack1.entityId(), 32.0, 10.5, 9, 1_100L);
		assertNotNull(soloSel.target());
		assertEquals(pack1.entityId(), soloSel.target().entityId());
	}

	@Test
	void toggleSprintKeyNeverBlinksAndMovementHumanizerSmoothsJumpsStrafesAndClicks() {
		// 1. ToggleKeyMapping writeKeyState toggles ONCE on ON and ONCE on OFF (fixes 20 Hz blink!)
		boolean[] keyDown = { false };
		int[] toggleCalls = { 0 };
		for (int i = 0; i < 20; i++) {
			com.dragsim.macro.client.core.HeldKeySlot.writeKeyState(true, true, keyDown[0], d -> {
				toggleCalls[0]++;
				if (d) keyDown[0] = !keyDown[0];
			});
		}
		assertTrue(keyDown[0]);
		assertEquals(1, toggleCalls[0], "toggleSprint must only press ONCE across 20 hold ticks");
		for (int i = 0; i < 5; i++) {
			com.dragsim.macro.client.core.HeldKeySlot.writeKeyState(false, true, keyDown[0], d -> {
				toggleCalls[0]++;
				if (d) keyDown[0] = !keyDown[0];
			});
		}
		assertFalse(keyDown[0]);
		assertEquals(2, toggleCalls[0], "toggleSprint release must only toggle ONCE");

		// 2. ZealotInputSession humanizes jumps (2..5 ticks), W<->S 1-tick neutral gap, and 2-tick A/D holds
		ZealotInputSession sess = new ZealotInputSession(new Random(42L));
		MoveWant j1 = sess.filterMovement(new MoveWant(true, false, false, false, true, true), false);
		MoveWant j2 = sess.filterMovement(new MoveWant(true, false, false, false, true, false), false);
		assertTrue(j1.jump() && j2.jump(), "single-tick jump request must latch >= 2 ticks");

		// W -> S reversal inserts a 1-tick neutral gap when not urgentBrake
		MoveWant gap = sess.filterMovement(new MoveWant(false, true, false, false, false, false), false);
		assertFalse(gap.forward() || gap.backward(), "W->S reversal must insert 1-tick neutral gap");
		MoveWant rev = sess.filterMovement(new MoveWant(false, true, false, false, false, false), false);
		assertTrue(rev.backward(), "backward activates cleanly on the next tick");
		// Urgent mid-air brake bypasses the 1-tick gap immediately
		sess.filterMovement(new MoveWant(true, false, false, false, true, false), true);
		MoveWant urgentBack = sess.filterMovement(new MoveWant(false, true, false, false, false, false), true);
		assertTrue(urgentBack.backward(), "urgent mid-air water brake must engage immediately");

		// 3. WASD Schmitt-trigger hysteresis prevents boundary flicker at 22.5°
		MoveWant prevRight = new MoveWant(true, false, false, true, true, false);
		MoveWant nearEdge = ZealotSteering.wasdForHeading(19.0, 0.0, false, true, prevRight);
		assertTrue(nearEdge.right(), "hysteresis must keep right held at 19° (within 6° of 22.5°)");

		// 4. Shortbow click cadence mixes quick cooldown taps (<230ms) with steady rhythm (>=230ms)
		Random rng = new Random(123L);
		int quick = 0, steady = 0;
		for (int i = 0; i < 200; i++) {
			long d = ZealotController.rollShortbowClickDelayMs(250L, rng);
			if (d < 230L) quick++;
			else steady++;
		}
		assertTrue(quick > 30 && steady > 80, "expected natural mix of cooldown taps and steady shots, got quick="
				+ quick + " steady=" + steady);
	}
}
