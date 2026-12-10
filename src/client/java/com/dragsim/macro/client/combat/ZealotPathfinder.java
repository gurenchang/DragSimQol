package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.RotationMath;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Fast 3D terrain-aware A* pathfinder with wall/cliff clearance costs, width-aware string-pulling,
 * and path-aligned AOTE/AOTV warp corridor validation.
 *
 * Pure grid search sits behind {@link WorldView} so mazes, pillars, overhanging Golem statues,
 * stairs, and cliff edges are unit-testable without a Minecraft client.
 */
public final class ZealotPathfinder {
	/** Max expanded nodes per search (< 0.4 ms typical in Dragon's Nest). */
	static final int MAX_EXPANDED_NODES = 900;
	/** Max horizontal search radius from start (blocks). */
	static final int MAX_SEARCH_RADIUS = 48;
	/** Max safe fall height for a single move (blocks). */
	static final int MAX_DROP_BLOCKS = 4;
	/** Soft penalty for walking right against a wall/pillar (encourages open-corridor centering). */
	private static final double WALL_ADJACENT_PENALTY = 0.85;
	/** Soft penalty for walking along a cliff/void rim. */
	private static final double CLIFF_ADJACENT_PENALTY = 2.6;
	/** Soft penalty for walking along the edge of water pools (e.g. Bruiser Hideout). */
	private static final double WATER_ADJACENT_PENALTY = 3.2;
	/** Mild 2-block inland buffer penalty around water pools so Jump Boost steps don't hug the shore. */
	private static final double WATER_BUFFER_PENALTY = 1.0;
	/** Heavy penalty for stepping UP onto a 1-block ridge next to water (prevents Jump Boost overshoots into holes). */
	private static final double WATER_STEP_UP_PENALTY = 8.0;
	/** Small cost for jumping up 1 block so flat paths around bumps are preferred. */
	private static final double STEP_UP_PENALTY = 0.65;
	/** Minimum unobstructed corridor distance required before firing an AOTE/AOTV warp (eliminates wall-TPs!). */
	static final double MIN_CORRIDOR_WARP_DIST = 7.2;
	/** Body-sweep ray check distance covering AOTE (8 m), Strong Dragon (10 m), and tuned AOTV (12 m). */
	private static final double MAX_WARP_SWEEP_DIST = 12.2;
	/** Natural level-to-slightly-upward warp pitch clamp (never aims downward into stairs/floors). */
	static final double MIN_WARP_PITCH_DEG = -8.5;
	static final double MAX_WARP_PITCH_DEG = 1.5;

	private static final int[][] DIRS = {
			{ 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 },
			{ 1, 1 }, { 1, -1 }, { -1, 1 }, { -1, -1 }
	};
	private static final int[][] CARDINALS = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
	private static final double[] SHOULDER_OFFSETS = { 0.0, -0.34, 0.34 };

	/** Minimal Minecraft-independent terrain view for pure A* + string-pulling tests. */
	public interface WorldView {
		/** Returns collision height in [0, 1] at (x, y, z): 0 = passable, <=0.55 = slab/stair, >0.55 = solid. */
		double blockHeight(int x, int y, int z);
		/** Whether the chunk containing (x, y, z) is loaded. */
		boolean isLoaded(int x, int y, int z);
		/** Whether (x, y, z) contains water/lava fluid. */
		default boolean isFluid(int x, int y, int z) { return false; }
	}

	public record Point(double x, double y, double z, boolean jumpNode) {
		public double horizDist(double ox, double oz) {
			return Math.hypot(x - ox, z - oz);
		}
	}

	/** Planned warp trajectory along a verified open corridor (used by both controller and 3D visualizer). */
	public record WarpPreview(double fromX, double fromY, double fromZ,
			double toX, double toY, double toZ, double yaw, double pitch, double clearDist) {
	}

	/** Immutable snapshot published by the pathfinder for execution and 3D rendering. */
	public record PathSnapshot(
			List<Point> points,
			int activeIndex,
			double goalX,
			double goalY,
			double goalZ,
			WarpPreview warpPreview,
			boolean partial,
			int expandedNodes,
			long computedAtMs) {

		public static PathSnapshot empty() {
			return new PathSnapshot(List.of(), 0, 0, 0, 0, null, false, 0, 0L);
		}

		public boolean isValid() {
			return !points.isEmpty() && activeIndex >= 0 && activeIndex < points.size();
		}

		public Point activeWaypoint() {
			return isValid() ? points.get(activeIndex) : null;
		}

		public PathSnapshot withActiveIndex(int nextIndex, WarpPreview nextWarp) {
			int clamped = points.isEmpty() ? 0 : Math.max(0, Math.min(points.size() - 1, nextIndex));
			return new PathSnapshot(points, clamped, goalX, goalY, goalZ, nextWarp, partial, expandedNodes, computedAtMs);
		}
	}

	private record Node(int x, int y, int z, double g, double f) implements Comparable<Node> {
		@Override
		public int compareTo(Node other) {
			return Double.compare(this.f, other.f);
		}
	}

	private PathSnapshot current = PathSnapshot.empty();

	public PathSnapshot snapshot() {
		return current;
	}

	public void clear() {
		current = PathSnapshot.empty();
	}

	/** Publishes a direct 1-leg escape path (e.g. water-to-shore climb) for the 3D visualizer. */
	public void publishDirect(double goalX, double goalY, double goalZ, boolean jump, WarpPreview warp, long nowMs) {
		current = new PathSnapshot(List.of(new Point(goalX, goalY, goalZ, jump)),
				0, goalX, goalY, goalZ, warp, false, 1, nowMs);
	}

	/** Finds the nearest dry, standable shore block from the player's water position (for swim/warp escape). */
	public static Point findNearestDryLand(Minecraft mc, int maxRadius) {
		if (mc == null || mc.player == null || mc.level == null) return null;
		return findNearestDryLand(clientWorldView(mc.level),
				mc.player.getX(), mc.player.getY(), mc.player.getZ(), maxRadius);
	}

	/** Pure nearest dry-shore search (searches dy = -1..+10 to cover deep Bruiser Hideout pools). */
	public static Point findNearestDryLand(WorldView world, double px, double py, double pz, int maxRadius) {
		int cx = (int) Math.floor(px);
		int cy = (int) Math.floor(py + 0.2);
		int cz = (int) Math.floor(pz);
		Point best = null;
		double bestScore = Double.MAX_VALUE;
		for (int r = 1; r <= maxRadius; r++) {
			for (int dx = -r; dx <= r; dx++) {
				for (int dz = -r; dz <= r; dz++) {
					if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
					int x = cx + dx;
					int z = cz + dz;
					for (int dy = -1; dy <= 10; dy++) {
						int y = cy + dy;
						if (!isStandable(world, x, y, z)) continue;
						// Prefer shore blocks near the player's height (easy swim-jump out over 1-block bank)
						double dist = Math.hypot(x + 0.5 - px, z + 0.5 - pz);
						double climbPen = dy > 1 ? (dy - 1) * 1.4 : (dy < 0 ? 0.5 : 0.0);
						double score = dist + climbPen;
						if (score < bestScore) {
							bestScore = score;
							best = new Point(x + 0.5, y, z + 0.5, dy >= 1);
						}
						break;
					}
				}
			}
			// Early exit once a close low-bank shore is found on an inner ring
			if (best != null && bestScore <= r + 1.5) {
				break;
			}
		}
		return best;
	}

	/**
	 * Counts consecutive clear non-solid blocks directly above the player's head across a small footprint
	 * (detects underwater overhangs/rock shelves that block both swimming up and vertical AOTE warps).
	 */
	public static int overheadClearance(Minecraft mc, int maxCheck) {
		if (mc == null || mc.player == null || mc.level == null) return 0;
		return overheadClearance(clientWorldView(mc.level),
				mc.player.getX(), mc.player.getY(), mc.player.getZ(), maxCheck);
	}

	public static int overheadClearance(WorldView world, double px, double py, double pz, int maxCheck) {
		int startY = (int) Math.floor(py + 1.82);
		double[] offsets = { 0.0, -0.26, 0.26 };
		int clear = 0;
		for (int dy = 0; dy < maxCheck; dy++) {
			int y = startY + dy;
			for (double ox : offsets) {
				for (double oz : offsets) {
					int bx = (int) Math.floor(px + ox);
					int bz = (int) Math.floor(pz + oz);
					if (!world.isLoaded(bx, y, bz) || world.blockHeight(bx, y, bz) > 0.05) {
						return clear;
					}
				}
			}
			clear++;
		}
		return clear;
	}

	/**
	 * Finds the nearest water/open column with >= 5 blocks of open vertical air above the water surface,
	 * used to swim cleanly out from underneath rock overhangs before firing a vertical AOTE rescue warp.
	 */
	public static Point findNearestOpenSkyWater(Minecraft mc, int maxRadius) {
		if (mc == null || mc.player == null || mc.level == null) return null;
		return findNearestOpenSkyWater(clientWorldView(mc.level),
				mc.player.getX(), mc.player.getY(), mc.player.getZ(), maxRadius);
	}

	public static Point findNearestOpenSkyWater(WorldView world, double px, double py, double pz, int maxRadius) {
		int cx = (int) Math.floor(px);
		int cy = (int) Math.floor(py + 0.2);
		int cz = (int) Math.floor(pz);
		Point best = null;
		double bestDist = Double.MAX_VALUE;
		for (int r = 1; r <= maxRadius; r++) {
			for (int dx = -r; dx <= r; dx++) {
				for (int dz = -r; dz <= r; dz++) {
					if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
					int x = cx + dx;
					int z = cz + dz;
					// Must have passable body space at swim height (or 1 block up/down)
					int swimY = Integer.MIN_VALUE;
					for (int dy : new int[] { 0, 1, -1, 2 }) {
						int ty = cy + dy;
						if (world.isLoaded(x, ty, z) && world.blockHeight(x, ty, z) <= 0.05
								&& world.blockHeight(x, ty + 1, z) <= 0.05) {
							swimY = ty;
							break;
						}
					}
					if (swimY == Integer.MIN_VALUE) continue;
					// Find water surface (or swimY + 1) and verify >= 5 consecutive clear blocks straight up
					int skyBase = swimY;
					while (skyBase < swimY + 4 && world.isFluid(x, skyBase, z)) {
						skyBase++;
					}
					boolean openAbove = true;
					for (int k = 0; k < 5; k++) {
						if (!world.isLoaded(x, skyBase + k, z) || world.blockHeight(x, skyBase + k, z) > 0.05) {
							openAbove = false;
							break;
						}
					}
					if (!openAbove) continue;
					double dist = Math.hypot(x + 0.5 - px, z + 0.5 - pz);
					if (dist < bestDist) {
						bestDist = dist;
						best = new Point(x + 0.5, skyBase, z + 0.5, false);
					}
				}
			}
			if (best != null) {
				break;
			}
		}
		return best;
	}

	/**
	 * Finds inland dry standable landing targets suitable for Stage 2 horizontal AOTE water rescue
	 * (prefers dry spots with dry cardinal neighbors at comfortable 4..10 m AOTE horizontal range).
	 */
	public static List<Point> findInlandDryCandidates(WorldView world, double px, double py, double pz, int maxRadius) {
		int cx = (int) Math.floor(px);
		int cy = (int) Math.floor(py);
		int cz = (int) Math.floor(pz);
		record ScoredPoint(Point pt, double score) {}
		List<ScoredPoint> found = new ArrayList<>();
		for (int dx = -maxRadius; dx <= maxRadius; dx++) {
			for (int dz = -maxRadius; dz <= maxRadius; dz++) {
				double hdist = Math.hypot(dx, dz);
				if (hdist < 3.0 || hdist > maxRadius) continue;
				int x = cx + dx;
				int z = cz + dz;
				for (int dy = 2; dy >= -10; dy--) {
					int y = cy + dy;
					if (!isStandable(world, x, y, z)) continue;
					int dryNeighbors = 0;
					for (int[] c : CARDINALS) {
						if (isStandable(world, x + c[0], y, z + c[1])
								|| isStandable(world, x + c[0], y + 1, z + c[1])
								|| isStandable(world, x + c[0], y - 1, z + c[1])) {
							dryNeighbors++;
						}
					}
					// Favor inland spots (3-4 dry neighbors) near ideal AOTE range (~7.5 m)
					double rangePen = Math.abs(hdist - 7.5) * 0.7;
					double edgePen = (4 - dryNeighbors) * 2.4;
					double climbPen = dy > 0 ? dy * 2.0 : 0.0;
					found.add(new ScoredPoint(new Point(x + 0.5, y, z + 0.5, false), rangePen + edgePen + climbPen));
					break;
				}
			}
		}
		found.sort((a, b) -> Double.compare(a.score(), b.score()));
		List<Point> out = new ArrayList<>(Math.min(24, found.size()));
		for (int i = 0; i < found.size() && i < 24; i++) {
			out.add(found.get(i).pt());
		}
		return out;
	}

	/**
	 * Measures unobstructed ray clearance for a steep upward AOTE warp across 3 shoulder rays.
	 */
	public static double probeUpwardWarpClearance(ClientLevel level, LocalPlayer player,
			double yaw, double pitch, double maxDist) {
		if (level == null || player == null) return 0.0;
		Vec3 eye = player.getEyePosition();
		Vec3 dir = directionVector(yaw, pitch);
		double yRad = Math.toRadians(yaw);
		double rx = -Math.cos(yRad);
		double rz = -Math.sin(yRad);
		double minClear = maxDist;
		for (double lat : new double[] { 0.0, -0.26, 0.26 }) {
			Vec3 origin = new Vec3(eye.x + rx * lat, eye.y, eye.z + rz * lat);
			Vec3 end = origin.add(dir.scale(maxDist));
			HitResult hit = level.clip(new ClipContext(
					origin, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
			double d = hit.getType() == HitResult.Type.MISS ? maxDist : origin.distanceTo(hit.getLocation());
			if (d < minClear) {
				minClear = d;
			}
		}
		return minClear;
	}

	/**
	 * Plans Stage 2 (horizontal) AOTE/AOTV water-rescue warp from an elevated mid-air apex straight onto
	 * verified dry inland ground (never over water or void).
	 */
	public static WarpPreview planHorizontalWaterRescue(Minecraft mc, Point fallbackShore) {
		if (mc == null || mc.player == null || mc.level == null) return null;
		ClientLevel level = mc.level;
		LocalPlayer player = mc.player;
		Vec3 eye = player.getEyePosition();
		double px = player.getX();
		double py = player.getY();
		double pz = player.getZ();

		WorldView view = clientWorldView(level);
		List<Point> candidates = new ArrayList<>(findInlandDryCandidates(view, px, py, pz, 14));
		if (fallbackShore != null) {
			candidates.add(fallbackShore);
		}
		List<WarpPreview> validOptions = new ArrayList<>(5);
		for (Point cand : candidates) {
			double dx = cand.x() - px;
			double dz = cand.z() - pz;
			double horiz = Math.hypot(dx, dz);
			if (horiz < 2.5) continue;
			double yaw = RotationMath.wrapDegrees(RotationMath.targetYaw(dx, dz));
			double rawPitch = RotationMath.targetPitch((cand.y() + 1.4) - eye.y, horiz);
			double pitch = RotationMath.clamp(rawPitch, -12.0, 28.0);
			WarpPreview wp = validateHorizontalWaterRescueVector(level, player, eye, yaw, pitch);
			if (wp != null) {
				validOptions.add(wp);
				if (validOptions.size() >= 4) {
					break;
				}
			}
		}
		if (!validOptions.isEmpty()) {
			// Pick randomly among the top verified inland landing spots so repeated rescues vary naturally.
			int pick = java.util.concurrent.ThreadLocalRandom.current().nextInt(validOptions.size());
			return validOptions.get(pick);
		}
		// Radial fallback: sweep 16 directions at gentle level/downward pitch for ANY clear dry landing
		for (double testPitch : new double[] { 6.0, 18.0, -4.0 }) {
			for (int i = 0; i < 16; i++) {
				double yaw = RotationMath.wrapDegrees(player.getYRot() + i * 22.5);
				WarpPreview wp = validateHorizontalWaterRescueVector(level, player, eye, yaw, testPitch);
				if (wp != null) {
					return wp;
				}
			}
		}
		return null;
	}

	private static WarpPreview validateHorizontalWaterRescueVector(ClientLevel level, LocalPlayer player,
			Vec3 eye, double yaw, double pitch) {
		Vec3 dir = directionVector(yaw, pitch);
		double yRad = Math.toRadians(yaw);
		double rx = -Math.cos(yRad);
		double rz = -Math.sin(yRad);
		double minClear = MAX_WARP_SWEEP_DIST;
		for (double dy : new double[] { 0.0, -0.75 }) {
			for (double lat : SHOULDER_OFFSETS) {
				Vec3 origin = new Vec3(eye.x + rx * lat, eye.y + dy, eye.z + rz * lat);
				Vec3 end = origin.add(dir.scale(MAX_WARP_SWEEP_DIST));
				HitResult hit = level.clip(new ClipContext(
						origin, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
				double d = hit.getType() == HitResult.Type.MISS ? MAX_WARP_SWEEP_DIST : origin.distanceTo(hit.getLocation());
				if (d < minClear) {
					minClear = d;
				}
			}
		}
		if (minClear < 3.4) {
			return null;
		}
		double estDist = Math.min(8.0, minClear - 0.7);
		Vec3 landEye = eye.add(dir.scale(estDist));
		double landFeetY = landEye.y - 1.55;
		if (!hasSafeLanding(level, landEye.x, landFeetY, landEye.z, 14)) {
			return null;
		}
		if (minClear > 9.5) {
			double farDist = Math.min(11.0, minClear - 0.7);
			Vec3 farEye = eye.add(dir.scale(farDist));
			if (!hasSafeLanding(level, farEye.x, farEye.y - 1.55, farEye.z, 14)) {
				return null;
			}
		}
		double floorY = findDryFloorY(level, landEye.x, landFeetY, landEye.z, 14);
		return new WarpPreview(player.getX(), player.getY() + 0.2, player.getZ(),
				landEye.x, floorY, landEye.z, yaw, pitch, minClear);
	}

	/** Computes (or updates) a 3D smoothed path in the live Minecraft world. */
	public PathSnapshot plan(Minecraft mc, double goalX, double goalY, double goalZ, long nowMs) {
		if (mc == null || mc.player == null || mc.level == null) {
			current = PathSnapshot.empty();
			return current;
		}
		ClientLevel level = mc.level;
		LocalPlayer player = mc.player;
		WorldView view = clientWorldView(level);
		current = plan(view, player.getX(), player.getY(), player.getZ(), goalX, goalY, goalZ, nowMs);
		return current;
	}

	/** Pure 3D A* + width-aware string-pulling (Minecraft-independent). */
	public static PathSnapshot plan(WorldView world, double startX, double startY, double startZ,
			double goalX, double goalY, double goalZ, long nowMs) {
		int sx = (int) Math.floor(startX);
		int sy = (int) Math.floor(startY + 0.15);
		int sz = (int) Math.floor(startZ);
		int gx = (int) Math.floor(goalX);
		int gy = (int) Math.floor(goalY + 0.15);
		int gz = (int) Math.floor(goalZ);

		// Snap start/goal Y slightly if entity is jumping/falling or standing on a slab.
		sy = snapToFloor(world, sx, sy, sz, 3);
		gy = snapToFloor(world, gx, gy, gz, 3);
		if (sy == Integer.MIN_VALUE || gy == Integer.MIN_VALUE) {
			return PathSnapshot.empty();
		}
		if (sx == gx && sy == gy && sz == gz) {
			return new PathSnapshot(List.of(new Point(goalX, gy, goalZ, false)),
					0, goalX, gy, goalZ, null, false, 1, nowMs);
		}

		PriorityQueue<Node> open = new PriorityQueue<>();
		Map<Long, Double> gScore = new HashMap<>(256);
		Map<Long, Long> parent = new HashMap<>(256);

		long startKey = pack(sx, sy, sz);
		double startH = heuristic(sx, sy, sz, gx, gy, gz);
		gScore.put(startKey, 0.0);
		open.add(new Node(sx, sy, sz, 0.0, startH));

		long bestKey = startKey;
		double bestH = startH;
		boolean reached = false;
		int expanded = 0;

		while (!open.isEmpty() && expanded < MAX_EXPANDED_NODES) {
			Node cur = open.poll();
			long curKey = pack(cur.x, cur.y, cur.z);
			Double knownG = gScore.get(curKey);
			if (knownG != null && cur.g > knownG + 1e-6) {
				continue;
			}
			expanded++;

			double curH = heuristic(cur.x, cur.y, cur.z, gx, gy, gz);
			if (curH < bestH) {
				bestH = curH;
				bestKey = curKey;
			}
			if (Math.abs(cur.x - gx) <= 1 && Math.abs(cur.z - gz) <= 1 && Math.abs(cur.y - gy) <= 1) {
				bestKey = curKey;
				reached = true;
				break;
			}

			for (int[] d : DIRS) {
				int nx = cur.x + d[0];
				int nz = cur.z + d[1];
				if (Math.abs(nx - sx) > MAX_SEARCH_RADIUS || Math.abs(nz - sz) > MAX_SEARCH_RADIUS) {
					continue;
				}
				boolean diag = d[0] != 0 && d[1] != 0;
				// Diagonal corner-cut guard: both orthogonal sides must be passable at current body height.
				if (diag && (!isBodyClear(world, cur.x + d[0], cur.y, cur.z)
						|| !isBodyClear(world, cur.x, cur.y, cur.z + d[1]))) {
					continue;
				}

				int ny = resolveStepY(world, cur.x, cur.y, cur.z, nx, nz, diag);
				if (ny == Integer.MIN_VALUE) {
					continue;
				}

				double moveCost = diag ? 1.41421356 : 1.0;
				if (ny > cur.y) {
					moveCost += STEP_UP_PENALTY;
					// Heavily penalize stepping up when water lies 2..5 blocks past the ridge (Jump Boost overshoot!)
					for (int k = 2; k <= 5; k++) {
						if (dropsIntoFluid(world, cur.x + d[0] * k, ny, cur.z + d[1] * k, MAX_DROP_BLOCKS + 2)) {
							moveCost += WATER_STEP_UP_PENALTY;
							break;
						}
					}
				} else if (ny < cur.y) {
					moveCost += (cur.y - ny) * 0.25;
				}
				moveCost += clearancePenalty(world, nx, ny, nz);

				long nKey = pack(nx, ny, nz);
				double tentativeG = cur.g + moveCost;
				Double prevG = gScore.get(nKey);
				if (prevG == null || tentativeG < prevG - 1e-6) {
					gScore.put(nKey, tentativeG);
					parent.put(nKey, curKey);
					double h = heuristic(nx, ny, nz, gx, gy, gz);
					open.add(new Node(nx, ny, nz, tentativeG, tentativeG + h * 1.15));
				}
			}
		}

		// Reconstruct raw voxel path
		List<Point> raw = new ArrayList<>();
		long trace = bestKey;
		while (trace != startKey && parent.containsKey(trace)) {
			int[] xyz = unpack(trace);
			long prevKey = parent.get(trace);
			int[] pxyz = unpack(prevKey);
			boolean jump = xyz[1] > pxyz[1];
			raw.add(new Point(xyz[0] + 0.5, xyz[1], xyz[2] + 0.5, jump));
			trace = prevKey;
		}
		Collections.reverse(raw);
		if (raw.isEmpty()) {
			return PathSnapshot.empty();
		}
		// Replace final voxel center with exact goal when reached
		if (reached) {
			Point last = raw.get(raw.size() - 1);
			raw.set(raw.size() - 1, new Point(goalX, last.y(), goalZ, last.jumpNode()));
		}

		List<Point> smoothed = smoothPath(world, startX, sy, startZ, raw);
		return new PathSnapshot(Collections.unmodifiableList(smoothed), 0,
				goalX, gy, goalZ, null, !reached, expanded, nowMs);
	}

	/**
	 * Advances the active waypoint index along the cached path as the player progresses,
	 * and optionally refreshes the warp corridor preview.
	 */
	public PathSnapshot advance(double px, double py, double pz, WarpPreview warpPreview) {
		if (!current.isValid()) {
			return current;
		}
		int idx = current.activeIndex();
		List<Point> pts = current.points();
		while (idx < pts.size() - 1) {
			Point wp = pts.get(idx);
			double reach = wp.jumpNode() ? 1.05 : 1.55;
			if (wp.horizDist(px, pz) <= reach && Math.abs(wp.y() - py) <= 1.8) {
				idx++;
			} else {
				break;
			}
		}
		current = current.withActiveIndex(idx, warpPreview);
		return current;
	}

	/**
	 * Evaluates whether an AOTE/AOTV teleport along the planned path corridor is clean and worthwhile.
	 *
	 * Guarantees:
	 *   1. Uses the smoothed path direction (NEVER raw goalYaw through a pillar/wall).
	 *   2. Computes a level-to-slightly-upward pitch [-8.5°, +1.5°] so AOTE never shoots into stairs/floor.
	 *   3. Sweeps 3 shoulder-width rays at BOTH eye height and chest/foot height for >= 7.2 m clear!
	 *   4. Verifies solid landing ground + 2-block headroom + meaningful progress (>= 5.0 m closer).
	 */
	public static WarpPreview planWarpAlongPath(Minecraft mc, PathSnapshot path, double minRemainingDist) {
		if (mc == null || mc.player == null || mc.level == null || path == null || !path.isValid()) {
			return null;
		}
		LocalPlayer player = mc.player;
		ClientLevel level = mc.level;
		Vec3 eye = player.getEyePosition();
		double px = player.getX();
		double py = player.getY();
		double pz = player.getZ();

		// Find the furthest path point >= 7.5 m along the smoothed corridor to aim the warp cleanly.
		Point aimPoint = pickWarpAimPoint(path, px, pz);
		if (aimPoint == null) {
			return null;
		}
		double totalGoalDist = Math.hypot(path.goalX() - px, path.goalZ() - pz);
		if (totalGoalDist < minRemainingDist) {
			return null;
		}

		double dx = aimPoint.x() - px;
		double dz = aimPoint.z() - pz;
		double horiz = Math.hypot(dx, dz);
		if (horiz < MIN_CORRIDOR_WARP_DIST) {
			return null;
		}

		double warpYaw = RotationMath.wrapDegrees(RotationMath.targetYaw(dx, dz));
		// Aim level-to-slightly-upward toward landing torso height; never aim downward into ground/steps.
		double rawPitch = RotationMath.targetPitch((aimPoint.y() + 1.45) - eye.y, horiz);
		double warpPitch = RotationMath.clamp(rawPitch, MIN_WARP_PITCH_DEG, MAX_WARP_PITCH_DEG);

		return validateWarpCorridor(level, player, eye, warpYaw, warpPitch, aimPoint.x(), aimPoint.z());
	}

	/**
	 * Validates a specific {@code (yaw, pitch)} warp vector with full shoulder-width + dual-height body sweep
	 * and landing-zone floor + headroom verification. Used both before starting AND before each chained warp click!
	 */
	public static WarpPreview validateWarpCorridor(ClientLevel level, LocalPlayer player, Vec3 eye,
			double yaw, double pitch, double refGoalX, double refGoalZ) {
		if (level == null || player == null || eye == null) {
			return null;
		}
		if (pitch < -20.0 || pitch > 6.0) {
			return null; // Reject downward/steep pitches that slam into stairs or ceiling
		}
		Vec3 dir = directionVector(yaw, pitch);
		double yRad = Math.toRadians(yaw);
		// Right-hand horizontal perpendicular for shoulder sweep
		double rx = -Math.cos(yRad);
		double rz = -Math.sin(yRad);

		double minClear = MAX_WARP_SWEEP_DIST;
		// Check 3 shoulder positions at BOTH eye level (0.0) and lower torso (-0.82, i.e. y+0.80)
		double[] heightOffsets = { 0.0, -0.82 };
		for (double dy : heightOffsets) {
			for (double lat : SHOULDER_OFFSETS) {
				Vec3 origin = new Vec3(eye.x + rx * lat, eye.y + dy, eye.z + rz * lat);
				Vec3 end = origin.add(dir.scale(MAX_WARP_SWEEP_DIST));
				HitResult hit = level.clip(new ClipContext(
						origin, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
				double d = hit.getType() == HitResult.Type.MISS
						? MAX_WARP_SWEEP_DIST
						: origin.distanceTo(hit.getLocation());
				if (d < minClear) {
					minClear = d;
				}
			}
		}

		if (minClear < MIN_CORRIDOR_WARP_DIST) {
			return null;
		}

		// Estimate AOTE (~8 m) landing point and verify solid floor + non-void + actual progress toward waypoint.
		double estDist = Math.min(8.0, minClear - 0.8);
		Vec3 landEye = eye.add(dir.scale(estDist));
		double landFeetY = landEye.y - 1.55;
		if (!hasSafeLanding(level, landEye.x, landFeetY, landEye.z)) {
			return null;
		}
		// If clear past 9.5 m, also verify Strong Dragon / tuned AOTV (~11.5 m) landing doesn't drop into void.
		if (minClear > 9.5) {
			double farDist = Math.min(11.5, minClear - 0.8);
			Vec3 farEye = eye.add(dir.scale(farDist));
			if (!hasSafeLanding(level, farEye.x, farEye.y - 1.55, farEye.z)) {
				return null;
			}
		}

		double curDist = Math.hypot(refGoalX - player.getX(), refGoalZ - player.getZ());
		double postDist = Math.hypot(refGoalX - landEye.x, refGoalZ - landEye.z);
		if (postDist + 4.5 >= curDist) {
			return null; // Must actually cover meaningful distance along the path (no pointless sideways/overshoot TPs)
		}

		return new WarpPreview(player.getX(), player.getY() + 0.15, player.getZ(),
				landEye.x, Math.max(landFeetY, player.getY()), landEye.z, yaw, pitch, minClear);
	}

	/** Picks the furthest point along the currently straight/clear smoothed path prefix for warping. */
	static Point pickWarpAimPoint(PathSnapshot path, double px, double pz) {
		List<Point> pts = path.points();
		int idx = path.activeIndex();
		if (idx < 0 || idx >= pts.size()) return null;
		Point first = pts.get(idx);
		// Only warp along the active unobstructed leg (don't try to warp through a corner to waypoint idx+2!)
		if (first.horizDist(px, pz) >= MIN_CORRIDOR_WARP_DIST) {
			return first;
		}
		// If we're very close (< 2.5 m) to a minor turn node, peek at the next leg if collinear enough.
		if (idx + 1 < pts.size() && first.horizDist(px, pz) <= 2.5) {
			Point second = pts.get(idx + 1);
			if (second.horizDist(px, pz) >= MIN_CORRIDOR_WARP_DIST) {
				return second;
			}
		}
		return null;
	}

	// ==================================================================== smoothing & grid helpers

	private static List<Point> smoothPath(WorldView world, double sx, int sy, double sz, List<Point> raw) {
		if (raw.size() <= 1) {
			return raw;
		}
		List<Point> out = new ArrayList<>();
		double ax = sx, ay = sy, az = sz;
		int i = 0;
		while (i < raw.size()) {
			int furthest = i;
			// Greedily pull string as far forward as a width-aware walkable corridor stays clear.
			for (int j = Math.min(raw.size() - 1, i + 18); j > i; j--) {
				Point cand = raw.get(j);
				if (isWalkCorridorClear(world, ax, ay, az, cand.x(), cand.y(), cand.z())) {
					furthest = j;
					break;
				}
			}
			Point chosen = raw.get(furthest);
			boolean needsJump = chosen.jumpNode() || chosen.y() > ay + 0.55;
			out.add(new Point(chosen.x(), chosen.y(), chosen.z(), needsJump));
			ax = chosen.x();
			ay = chosen.y();
			az = chosen.z();
			i = furthest + 1;
		}
		return out;
	}

	/** Width-aware 2D+Y corridor check used by string-pulling so shortcuts never clip pillar corners or cliffs. */
	static boolean isWalkCorridorClear(WorldView world, double x1, double y1, double z1,
			double x2, double y2, double z2) {
		// Never string-pull across vertical climbs/drops > 0 blocks (keep exact stair/jump vertices!).
		if (Math.abs(y2 - y1) > 0.1) {
			return false;
		}
		double dx = x2 - x1;
		double dz = z2 - z1;
		double dist = Math.hypot(dx, dz);
		if (dist < 0.25) return true;
		int steps = (int) Math.ceil(dist * 2.5);
		double rx = -dz / dist;
		double rz = dx / dist;
		int y = (int) Math.round(y1);

		for (int s = 1; s <= steps; s++) {
			double t = s / (double) steps;
			double cx = x1 + dx * t;
			double cz = z1 + dz * t;
			for (double lat : SHOULDER_OFFSETS) {
				int bx = (int) Math.floor(cx + rx * lat);
				int bz = (int) Math.floor(cz + rz * lat);
				if (!isStandable(world, bx, y, bz)) {
					return false;
				}
			}
		}
		return true;
	}

	private static int resolveStepY(WorldView world, int fromX, int fromY, int fromZ,
			int toX, int toZ, boolean diag) {
		// Flat walk (dy = 0)
		if (isStandable(world, toX, fromY, toZ)) {
			return fromY;
		}
		// 1-block step-up (dy = +1): requires headroom above start AND target, plus clean diag corners
		if (isPassable(world, fromX, fromY + 2, fromZ) && isStandable(world, toX, fromY + 1, toZ)) {
			if (!diag || (isBodyClear(world, toX, fromY + 1, fromZ)
					&& isBodyClear(world, fromX, fromY + 1, toZ))) {
				return fromY + 1;
			}
		}
		// Safe drop down (dy = -1..-MAX_DROP_BLOCKS): head must fit entering (toX, fromY, toZ)
		if (isBodyClear(world, toX, fromY, toZ)) {
			for (int drop = 1; drop <= MAX_DROP_BLOCKS; drop++) {
				int ny = fromY - drop;
				if (!isPassable(world, toX, ny + 1, toZ)) {
					break;
				}
				if (isStandable(world, toX, ny, toZ)) {
					return ny;
				}
			}
		}
		return Integer.MIN_VALUE;
	}

	private static double clearancePenalty(WorldView world, int x, int y, int z) {
		double pen = 0.0;
		for (int[] c : CARDINALS) {
			int ax = x + c[0];
			int az = z + c[1];
			if (dropsIntoFluid(world, ax, y, az, MAX_DROP_BLOCKS)) {
				pen += WATER_ADJACENT_PENALTY;
			} else if (!isBodyClear(world, ax, y, az)) {
				pen += WALL_ADJACENT_PENALTY;
			} else if (!hasGroundWithin(world, ax, y - 1, az, MAX_DROP_BLOCKS)) {
				pen += CLIFF_ADJACENT_PENALTY;
			}
			// 2-block shoreline buffer: gently steer A* inland from elevated water rims
			int bx = x + c[0] * 2;
			int bz = z + c[1] * 2;
			if (dropsIntoFluid(world, bx, y, bz, MAX_DROP_BLOCKS)) {
				pen += WATER_BUFFER_PENALTY;
			}
		}
		return pen;
	}

	/** True if the column at (x, z) encounters fluid before any solid floor within {@code maxDrop} blocks below {@code y}. */
	static boolean dropsIntoFluid(WorldView world, int x, int y, int z, int maxDrop) {
		for (int dy = 0; dy <= maxDrop + 1; dy++) {
			int ty = y - dy;
			if (!world.isLoaded(x, ty, z)) return false;
			if (world.isFluid(x, ty, z)) return true;
			if (dy >= 1 && world.blockHeight(x, ty, z) > 0.55) return false;
		}
		return false;
	}

	/** Pure fluid-aware dry-ground check below (x, y, z): returns false if water/lava or void is hit first. */
	public static boolean hasDryGroundBelow(WorldView world, double x, double y, double z, int maxDrop) {
		int bx = (int) Math.floor(x);
		int bz = (int) Math.floor(z);
		int startY = (int) Math.floor(y + 0.2);
		for (int dy = 0; dy <= maxDrop; dy++) {
			int ty = startY - dy;
			if (!world.isLoaded(bx, ty, bz)) return false;
			if (world.isFluid(bx, ty, bz)) return false;
			if (world.blockHeight(bx, ty, bz) > 0.05) {
				return !world.isFluid(bx, ty + 1, bz);
			}
		}
		return false;
	}

	private static int snapToFloor(WorldView world, int x, int y, int z, int range) {
		if (isStandable(world, x, y, z)) return y;
		for (int d = 1; d <= range; d++) {
			if (isStandable(world, x, y - d, z)) return y - d;
			if (isStandable(world, x, y + d, z)) return y + d;
		}
		return Integer.MIN_VALUE;
	}

	static boolean isStandable(WorldView world, int x, int y, int z) {
		if (!world.isLoaded(x, y, z)) return false;
		if (world.isFluid(x, y, z) || world.isFluid(x, y + 1, z) || world.isFluid(x, y - 1, z)) {
			return false;
		}
		// Floor below must have solid collision; feet & head must be passable (<=0.55 slab at feet allowed).
		return world.blockHeight(x, y - 1, z) > 0.55
				&& world.blockHeight(x, y, z) <= 0.55
				&& world.blockHeight(x, y + 1, z) <= 0.01;
	}

	private static boolean isBodyClear(WorldView world, int x, int y, int z) {
		return world.isLoaded(x, y, z)
				&& world.blockHeight(x, y, z) <= 0.55
				&& world.blockHeight(x, y + 1, z) <= 0.01;
	}

	private static boolean isPassable(WorldView world, int x, int y, int z) {
		return world.isLoaded(x, y, z) && world.blockHeight(x, y, z) <= 0.01;
	}

	private static boolean hasGroundWithin(WorldView world, int x, int startY, int z, int maxDrop) {
		for (int dy = 0; dy <= maxDrop; dy++) {
			if (!world.isLoaded(x, startY - dy, z)) return false;
			if (world.isFluid(x, startY - dy, z)) return false;
			if (world.blockHeight(x, startY - dy, z) > 0.55) return true;
		}
		return false;
	}

	private static boolean hasSafeLanding(ClientLevel level, double x, double feetY, double z) {
		return hasSafeLanding(level, x, feetY, z, MAX_DROP_BLOCKS + 2);
	}

	private static boolean hasSafeLanding(ClientLevel level, double x, double feetY, double z, int maxDrop) {
		int bx = (int) Math.floor(x);
		int bz = (int) Math.floor(z);
		int sy = (int) Math.floor(feetY + 0.3);
		for (int dy = 0; dy <= maxDrop; dy++) {
			BlockPos pos = new BlockPos(bx, sy - dy, bz);
			if (!level.isLoaded(pos)) return false;
			if (!level.getFluidState(pos).isEmpty()) return false;
			if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) {
				// Confirm 2-block dry headroom above the floor we'd land on
				BlockPos head1 = pos.above();
				BlockPos head2 = pos.above(2);
				return level.getFluidState(head1).isEmpty()
						&& level.getFluidState(head2).isEmpty()
						&& level.getBlockState(head1).getCollisionShape(level, head1).isEmpty()
						&& level.getBlockState(head2).getCollisionShape(level, head2).isEmpty();
			}
		}
		return false;
	}

	private static double findDryFloorY(ClientLevel level, double x, double feetY, double z, int maxDrop) {
		int bx = (int) Math.floor(x);
		int bz = (int) Math.floor(z);
		int sy = (int) Math.floor(feetY + 0.3);
		for (int dy = 0; dy <= maxDrop; dy++) {
			BlockPos pos = new BlockPos(bx, sy - dy, bz);
			if (!level.isLoaded(pos)) break;
			if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) {
				return pos.getY() + 1.0;
			}
		}
		return feetY;
	}

	private static WorldView clientWorldView(ClientLevel level) {
		BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
		return new WorldView() {
			@Override
			public double blockHeight(int x, int y, int z) {
				scratch.set(x, y, z);
				BlockState state = level.getBlockState(scratch);
				if (state.isAir()) return 0.0;
				VoxelShape shape = state.getCollisionShape(level, scratch);
				if (shape.isEmpty()) return 0.0;
				return shape.max(net.minecraft.core.Direction.Axis.Y);
			}

			@Override
			public boolean isLoaded(int x, int y, int z) {
				scratch.set(x, y, z);
				return level.isLoaded(scratch);
			}

			@Override
			public boolean isFluid(int x, int y, int z) {
				scratch.set(x, y, z);
				return !level.getFluidState(scratch).isEmpty();
			}
		};
	}

	private static double heuristic(int x, int y, int z, int gx, int gy, int gz) {
		int dx = Math.abs(x - gx);
		int dz = Math.abs(z - gz);
		int dy = Math.abs(y - gy);
		int min = Math.min(dx, dz);
		int max = Math.max(dx, dz);
		return (max - min) + min * 1.41421356 + dy * 1.1;
	}

	private static Vec3 directionVector(double yawDeg, double pitchDeg) {
		double yRad = Math.toRadians(yawDeg);
		double pRad = Math.toRadians(pitchDeg);
		double cosP = Math.cos(pRad);
		return new Vec3(-Math.sin(yRad) * cosP, -Math.sin(pRad), Math.cos(yRad) * cosP);
	}

	private static long pack(int x, int y, int z) {
		return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFFL);
	}

	private static int[] unpack(long key) {
		int x = (int) (key >> 38);
		int z = (int) ((key << 26) >> 38);
		int y = (int) ((key << 52) >> 52);
		return new int[] { x, y, z };
	}
}
