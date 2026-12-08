package com.dragsim.macro.client.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dragsim.macro.client.combat.ZealotPathfinder.PathSnapshot;
import com.dragsim.macro.client.combat.ZealotPathfinder.Point;
import com.dragsim.macro.client.combat.ZealotPathfinder.WorldView;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ZealotPathfinderTest {

	/** Simple flat floor test world at Y=4 (standable at Y=5) with custom solid/fluid/void overrides. */
	private static final class GridWorld implements WorldView {
		private final Map<String, Double> overrides = new HashMap<>();
		private final java.util.Set<String> fluids = new java.util.HashSet<>();
		private final int floorY;

		GridWorld(int floorY) {
			this.floorY = floorY;
		}

		void setBlock(int x, int y, int z, double height) {
			overrides.put(x + "," + y + "," + z, height);
		}

		void setWater(int x, int y, int z) {
			setBlock(x, y, z, 0.0);
			fluids.add(x + "," + y + "," + z);
		}

		void carvePit(int xMin, int xMax, int zMin, int zMax) {
			for (int x = xMin; x <= xMax; x++) {
				for (int z = zMin; z <= zMax; z++) {
					setBlock(x, floorY, z, 0.0);
				}
			}
		}

		@Override
		public double blockHeight(int x, int y, int z) {
			Double ov = overrides.get(x + "," + y + "," + z);
			if (ov != null) return ov;
			return y == floorY ? 1.0 : 0.0;
		}

		@Override
		public boolean isLoaded(int x, int y, int z) {
			return true;
		}

		@Override
		public boolean isFluid(int x, int y, int z) {
			return fluids.contains(x + "," + y + "," + z);
		}
	}

	@Test
	void openGroundStringPullsToDirectSingleSegment() {
		GridWorld world = new GridWorld(4);
		PathSnapshot path = ZealotPathfinder.plan(world, 0.5, 5.0, 0.5, 16.5, 5.0, 6.5, 1_000L);
		assertTrue(path.isValid());
		assertFalse(path.partial());
		assertEquals(1, path.points().size(), "open terrain must string-pull straight to goal");
		assertEquals(16.5, path.points().get(0).x(), 1e-6);
		assertEquals(6.5, path.points().get(0).z(), 1e-6);
	}

	@Test
	void routesCleanlyAroundOverhangingGolemStatueWithoutClipping() {
		GridWorld world = new GridWorld(4);
		// Replicate exact pre-spawn Golem statue centered at (0, 5..7, 8):
		// Y=5 cross + stairs, Y=6 full 3x3 + arms overhang!
		for (int x = -1; x <= 1; x++) world.setBlock(x, 5, 8, 1.0);
		world.setBlock(0, 5, 7, 1.0);
		world.setBlock(0, 5, 9, 1.0);
		world.setBlock(-2, 5, 8, 1.0);
		world.setBlock(2, 5, 8, 1.0);
		for (int x = -1; x <= 1; x++) {
			for (int z = 7; z <= 9; z++) {
				world.setBlock(x, 6, z, 1.0);
			}
		}
		world.setBlock(-2, 6, 8, 1.0);
		world.setBlock(2, 6, 8, 1.0);

		PathSnapshot path = ZealotPathfinder.plan(world, 0.5, 5.0, 2.5, 0.5, 5.0, 14.5, 1_000L);
		assertTrue(path.isValid());
		assertFalse(path.partial());
		assertTrue(path.points().size() >= 2, "must bend around the 5-wide Golem statue");
		for (Point p : path.points()) {
			int bx = (int) Math.floor(p.x());
			int by = (int) Math.round(p.y());
			int bz = (int) Math.floor(p.z());
			assertTrue(ZealotPathfinder.isStandable(world, bx, by, bz),
					"every path vertex must have full 2-block headroom: " + p);
		}
	}

	@Test
	void climbsOneBlockStepAndAvoidsVoidPit() {
		GridWorld world = new GridWorld(4);
		// Build a 1-block-tall platform at z >= 5 (Y=5 solid, standable at Y=6)
		for (int x = -6; x <= 6; x++) {
			for (int z = 5; z <= 12; z++) {
				world.setBlock(x, 5, z, 1.0);
			}
		}
		// Carve a deep void pit right across x=[-2..2], z=[2..4]
		world.carvePit(-2, 2, 2, 4);

		PathSnapshot path = ZealotPathfinder.plan(world, 0.5, 5.0, 0.5, 0.5, 6.0, 9.5, 1_000L);
		assertTrue(path.isValid());
		assertFalse(path.partial());
		// Must route around the void pit and step up onto Y=6 with a jumpNode
		boolean hasJump = path.points().stream().anyMatch(Point::jumpNode);
		assertTrue(hasJump, "1-block step-up must be flagged as jumpNode");
		for (Point p : path.points()) {
			boolean insidePit = p.x() >= -2.0 && p.x() < 3.0 && p.z() >= 2.0 && p.z() < 5.0;
			assertFalse(insidePit, "path must never enter void pit: " + p);
		}
	}

	@Test
	void pickWarpAimPointOnlyWarpsAlongClearActiveLeg() {
		PathSnapshot shortTurn = new PathSnapshot(
				java.util.List.of(new Point(4.0, 5.0, 0.0, false), new Point(4.0, 5.0, 18.0, false)),
				0, 4.0, 5.0, 18.0, null, false, 10, 1_000L);
		// 4m before a 90° corner: must NOT warp through the corner wall
		assertNull(ZealotPathfinder.pickWarpAimPoint(shortTurn, 0.0, 0.0));

		// Long clear straight leg (>= 7.2m): valid warp aim point
		PathSnapshot longStraight = new PathSnapshot(
				java.util.List.of(new Point(14.0, 5.0, 0.0, false)),
				0, 14.0, 5.0, 0.0, null, false, 10, 1_000L);
		Point aim = ZealotPathfinder.pickWarpAimPoint(longStraight, 0.0, 0.0);
		assertNotNull(aim);
		assertEquals(14.0, aim.x(), 1e-6);
	}

	@Test
	void routesAroundWaterPoolAndFindsNearestDryShoreFromWater() {
		GridWorld world = new GridWorld(4);
		// Build a 3x3 water pool at x=[-1..1], z=[4..6] (water at Y=4, solid floor at Y=3)
		for (int x = -1; x <= 1; x++) {
			for (int z = 4; z <= 6; z++) {
				world.setWater(x, 4, z);
				world.setBlock(x, 3, z, 1.0);
			}
		}

		// A* must route around the water pool instead of walking into it
		PathSnapshot path = ZealotPathfinder.plan(world, 0.5, 5.0, 1.5, 0.5, 5.0, 9.5, 1_000L);
		assertTrue(path.isValid());
		assertFalse(path.partial());
		for (Point p : path.points()) {
			int bx = (int) Math.floor(p.x());
			int bz = (int) Math.floor(p.z());
			assertFalse(world.isFluid(bx, 4, bz), "path must never step onto water: " + p);
		}

		// Standing inside the center of the water pool finds the nearest dry shore bank at Y=5
		Point shore = ZealotPathfinder.findNearestDryLand(world, 0.5, 4.0, 5.5, 8);
		assertNotNull(shore);
		assertEquals(5.0, shore.y(), 1e-6);
		assertFalse(world.isFluid((int) Math.floor(shore.x()), 4, (int) Math.floor(shore.z())));
		assertTrue(shore.horizDist(0.5, 5.5) <= 2.6, "must pick closest shore bank, got dist=" + shore.horizDist(0.5, 5.5));
	}
}
