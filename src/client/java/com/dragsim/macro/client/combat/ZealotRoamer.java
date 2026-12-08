package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.core.RotationMath;

/**
 * Automatic patrol waypoint generator when no Zealots are currently within scan/LOS range.
 *
 * Uses the 8 walked Dragon's Nest ring sectors measured directly from the 2026-12-08 replay
 * around the central Dragon Altar (-671, 5, -276), plus an underground Bruiser Hideout ring
 * (Y < 0, X=[-700,-657], Z=[-323,-247]). Outside both zones, returns a forward cruise point.
 */
public final class ZealotRoamer {
	public record Waypoint(double x, double y, double z) {
	}

	/** Walked open-ground centroids around the Dragon's Nest ring (clockwise order). */
	static final Waypoint[] DRAGONS_NEST_RING = {
			new Waypoint(-638.0, 5.0, -262.0), // East-South
			new Waypoint(-650.0, 5.0, -236.0), // South-East
			new Waypoint(-678.0, 5.0, -260.0), // South-West (inner altar clear)
			new Waypoint(-702.0, 5.0, -270.0), // West-South
			new Waypoint(-708.0, 5.0, -285.0), // West (clear of the (-715,5,-290) Golem spawn statue)
			new Waypoint(-690.0, 5.0, -324.0), // North-West
			new Waypoint(-642.0, 5.0, -324.0), // North-East
			new Waypoint(-633.0, 7.0, -295.0), // East-North
	};

	/** Underground Bruiser Hideout loop (observed Bruiser spawn bounds X=[-700,-657], Y=[-16,-5], Z=[-323,-247]). */
	static final Waypoint[] BRUISER_RING = {
			new Waypoint(-665.0, -10.0, -260.0),
			new Waypoint(-692.0, -10.0, -260.0),
			new Waypoint(-692.0, -10.0, -310.0),
			new Waypoint(-665.0, -10.0, -310.0),
	};

	private static final double ARRIVAL_RADIUS = 8.5;
	private static final double MAX_RING_ENGAGE_DIST = 90.0;

	private int index = -1;
	private int direction = 1; // +1 or -1 around the ring
	private boolean usingBruiserRing;

	public void reset() {
		index = -1;
		direction = 1;
		usingBruiserRing = false;
	}

	/**
	 * Returns the next patrol waypoint for the player at {@code (px, py, pz)} facing {@code playerYaw}.
	 * Advances automatically when within {@link #ARRIVAL_RADIUS} blocks of the active waypoint.
	 */
	public Waypoint currentWaypoint(double px, double py, double pz, double playerYaw, boolean bruiserMode) {
		boolean wantBruiser = bruiserMode && py < -1.0;
		Waypoint[] ring = wantBruiser ? BRUISER_RING : DRAGONS_NEST_RING;
		if (index < 0 || wantBruiser != usingBruiserRing) {
			usingBruiserRing = wantBruiser;
			int nearest = nearestIndex(ring, px, pz);
			if (horizDist(px, pz, ring[nearest]) > MAX_RING_ENGAGE_DIST) {
				// Outside both known End arenas: cruise 14m ahead along current heading.
				return cruiseAhead(px, py, pz, playerYaw);
			}
			// Pick the adjacent waypoint most aligned with the player's current heading.
			int nextCw = (nearest + 1) % ring.length;
			int nextCcw = (nearest - 1 + ring.length) % ring.length;
			double errCw = Math.abs(RotationMath.yawDelta(yawTo(px, pz, ring[nextCw]), playerYaw));
			double errCcw = Math.abs(RotationMath.yawDelta(yawTo(px, pz, ring[nextCcw]), playerYaw));
			direction = errCw <= errCcw ? 1 : -1;
			index = direction > 0 ? nextCw : nextCcw;
		}
		Waypoint wp = ring[index];
		if (horizDist(px, pz, wp) > MAX_RING_ENGAGE_DIST) {
			return cruiseAhead(px, py, pz, playerYaw);
		}
		if (horizDist(px, pz, wp) <= ARRIVAL_RADIUS) {
			index = (index + direction + ring.length) % ring.length;
			wp = ring[index];
		}
		return wp;
	}

	/** Advances immediately to the next ring waypoint (e.g. if current waypoint became blocked). */
	public void skipCurrent() {
		if (index < 0) return;
		Waypoint[] ring = usingBruiserRing ? BRUISER_RING : DRAGONS_NEST_RING;
		index = (index + direction + ring.length) % ring.length;
	}

	private static int nearestIndex(Waypoint[] ring, double px, double pz) {
		int best = 0;
		double bestDist = Double.MAX_VALUE;
		for (int i = 0; i < ring.length; i++) {
			double d = horizDist(px, pz, ring[i]);
			if (d < bestDist) {
				bestDist = d;
				best = i;
			}
		}
		return best;
	}

	private static double horizDist(double px, double pz, Waypoint w) {
		return Math.hypot(w.x() - px, w.z() - pz);
	}

	private static double yawTo(double px, double pz, Waypoint w) {
		return RotationMath.targetYaw(w.x() - px, w.z() - pz);
	}

	private static Waypoint cruiseAhead(double px, double py, double pz, double yaw) {
		double rad = Math.toRadians(yaw);
		double dx = -Math.sin(rad) * 14.0;
		double dz = Math.cos(rad) * 14.0;
		return new Waypoint(px + dx, py, pz + dz);
	}
}
