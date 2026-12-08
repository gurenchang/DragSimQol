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
import com.dragsim.macro.client.core.RotationMath;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ZealotBotLogicTest {

	static Stream<Arguments> zealotNameCases() {
		return Stream.of(
				Arguments.of("§8[§7Lv55§8] §cZealot §a13,000§f/§a13,000§c❤", ZealotType.NORMAL),
				Arguments.of("[Lv55] Zealot 13,000/13,000", ZealotType.NORMAL),
				Arguments.of("§8[§7Lv100§8] §cZealot Bruiser §a65,000§f/§a65,000§c❤", ZealotType.BRUISER),
				Arguments.of("§8[§7Lv100§8] §dSpecial Zealot §a2,000§f/§a2,000§c❤", ZealotType.SPECIAL),
				Arguments.of("Special Zealot", ZealotType.SPECIAL),
				Arguments.of("[Lv45] Enderman 4,500/4,500", null),
				Arguments.of("[Lv55] Obsidian Defender 10,000/10,000", null),
				Arguments.of("[Lv55] Watcher 9,500/9,500", null),
				Arguments.of("[Lv85] Voidling Fanatic 750k/750k", null),
				Arguments.of("", null),
				Arguments.of(null, null));
	}

	@ParameterizedTest
	@MethodSource("zealotNameCases")
	void zealotTypeParserMatchesOnlyZealots(String raw, ZealotType expected) {
		assertEquals(expected, ZealotType.parse(raw));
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
		return new Candidate(id, type, x, 5.0, z, 6.6, dist, dist, yaw, 0.0, los, 1);
	}

	@Test
	void targetSelectorPrefersSpecialThenClustersWithStickinessAndIgnore() {
		ZealotTargetSelector sel = new ZealotTargetSelector();
		// Isolated close normal (10m, cluster=1) vs 3-mob cluster further away (14m, cluster=3),
		// symmetric yaw error (±36.9°), separated by >14m (> 8.5m cluster radius)
		Candidate lone = cand(1, ZealotType.NORMAL, -6.0, 8.0, 10.0, 36.9, true);
		Candidate c1 = cand(2, ZealotType.NORMAL, 8.4, 11.2, 14.0, -36.9, true);
		Candidate c2 = cand(3, ZealotType.NORMAL, 11.4, 11.2, 16.0, -45.5, true);
		Candidate c3 = cand(4, ZealotType.NORMAL, 8.4, 14.2, 16.5, -30.6, true);

		Selection s1 = sel.select(List.of(lone, c1, c2, c3), 0.0, -1, 19.0, 8.5, 1_000L);
		assertNotNull(s1.target());
		assertEquals(2, s1.target().entityId(), "triple cluster should beat lone closer mob");
		assertEquals(3, s1.target().clusterSize());

		// Special Zealot wins even when further away
		Candidate special = cand(9, ZealotType.SPECIAL, 0, 28, 28.0, 0.0, true);
		Selection s2 = sel.select(List.of(lone, c1, c2, c3, special), 0.0, 2, 19.0, 8.5, 1_100L);
		assertEquals(9, s2.target().entityId());

		// Stickiness holds current target against an identical competitor
		Candidate left = cand(10, ZealotType.NORMAL, -5, 10, 11.2, -26.0, true);
		Candidate right = cand(11, ZealotType.NORMAL, 5, 10, 11.2, 26.0, true);
		assertEquals(11, sel.select(List.of(left, right), 0.0, 11, 19.0, 8.5, 1_200L).target().entityId());

		// Ignoring hides target until expiry
		sel.ignore(11, 1_200L, 1_000L);
		assertEquals(10, sel.select(List.of(left, right), 0.0, 11, 19.0, 8.5, 1_500L).target().entityId());
		assertFalse(sel.isIgnored(11, 2_200L));
	}

	@Test
	void roamerTracksNestAndBruiserRingsAndCruisesOutsideArena() {
		ZealotRoamer roamer = new ZealotRoamer();
		// Standing right near waypoint 0 (-638, 5, -262)
		Waypoint w1 = roamer.currentWaypoint(-638.0, 5.0, -262.0, 15.0, false);
		assertNotNull(w1);
		// Arriving at w1 advances to a different waypoint
		Waypoint w2 = roamer.currentWaypoint(w1.x(), w1.y(), w1.z(), 15.0, false);
		assertNotEquals(w1, w2);

		// Underground in Bruiser mode switches to Bruiser ring (Y == -10)
		Waypoint bruiser = roamer.currentWaypoint(-670.0, -10.0, -270.0, 0.0, true);
		assertEquals(-10.0, bruiser.y(), 1e-6);

		// Far outside both rings cruises 14m ahead along facing yaw (0 = +Z)
		roamer.reset();
		Waypoint cruise = roamer.currentWaypoint(0.0, 64.0, 0.0, 0.0, false);
		assertEquals(0.0, cruise.x(), 1e-6);
		assertEquals(14.0, cruise.z(), 1e-6);
	}

	static Stream<Arguments> wasdCases() {
		return Stream.of(
				// desiredYaw, cameraYaw, jump -> forward, back, left, right, sprint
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
	void aimConvergesAcrossWrapWithoutOvershootAndClampsPitch() {
		ZealotAim aim = new ZealotAim();
		aim.syncTo(170.0, 0.0);
		for (int i = 0; i < 40; i++) {
			aim.step(-170.0, 60.0, 180.0);
		}
		assertTrue(Math.abs(RotationMath.yawDelta(-170.0, aim.yaw())) < 0.5, "yaw should settle on -170");
		assertEquals(35.0, aim.pitch(), 0.5, "target pitch should clamp to MAX_PITCH (+35°)");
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
				// type, dist, los, crosshairOnTarget, angErr, now, readyAt -> expected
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
	void stuckDetectorCatchesWallPacingAndCollisionAndAbandonsUnkillableNormal() {
		// Micro-pacing 0.55m along a Golem wall for 850ms triggers stuck recovery
		assertTrue(ZealotController.isStuck(0.55, 850L, 0));
		// Sustained horizontal collision triggers early even before 850ms
		assertTrue(ZealotController.isStuck(0.40, 400L, 8));
		// Clear sprinting displacement (>= 1.25m) is never stuck
		assertFalse(ZealotController.isStuck(2.50, 850L, 10));
		assertFalse(ZealotController.isStuck(0.40, 300L, 2));

		// Normal/Bruiser abandoned after 2 casts + settle; Special never abandoned early
		assertFalse(ZealotController.shouldAbandonUnkillable(ZealotType.NORMAL, 1, 2_000L, 1_000L));
		assertFalse(ZealotController.shouldAbandonUnkillable(ZealotType.NORMAL, 2, 1_400L, 1_000L));
		assertTrue(ZealotController.shouldAbandonUnkillable(ZealotType.NORMAL, 2, 1_700L, 1_000L));
		assertTrue(ZealotController.shouldAbandonUnkillable(ZealotType.BRUISER, 2, 1_700L, 1_000L));
		assertFalse(ZealotController.shouldAbandonUnkillable(ZealotType.SPECIAL, 5, 5_000L, 1_000L));
	}
}
