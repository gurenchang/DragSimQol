package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.combat.ZealotTarget.Candidate;
import com.dragsim.macro.client.core.RotationMath;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Cluster-aware target selector tuned for homing bounce weapons (Flower of Truth: up to 3 hits
 * within ~8.5 m hop radius, ~19 m effective range).
 *
 * Pure logic — no Minecraft client dependencies.
 */
public final class ZealotTargetSelector {
	/** Flower of Truth hits up to 3 mobs per cast; extra neighbors beyond 3 add diminishing value. */
	private static final int MAX_BOUNCE_CLUSTER = 3;
	/** Temporary ignore duration when a target cannot be killed or reached. */
	static final long DEFAULT_IGNORE_MS = 3_000L;
	/** Bonus keeping the current target so the bot doesn't oscillate between equal Zealots. */
	private static final double STICKINESS_BONUS = 22.0;

	private final Map<Integer, Long> ignoredUntil = new HashMap<>();

	public void reset() {
		ignoredUntil.clear();
	}

	public void ignore(int entityId, long nowMs) {
		ignore(entityId, nowMs, DEFAULT_IGNORE_MS);
	}

	public void ignore(int entityId, long nowMs, long durationMs) {
		ignoredUntil.put(entityId, nowMs + Math.max(500L, durationMs));
	}

	public boolean isIgnored(int entityId, long nowMs) {
		Long until = ignoredUntil.get(entityId);
		return until != null && nowMs < until;
	}

	/**
	 * Annotates every candidate with its cluster size (1 + neighbors within {@code clusterRadius})
	 * and picks the best non-ignored target.
	 */
	public Selection select(List<Candidate> rawCandidates, double playerYaw, int currentTargetId,
			double weaponRange, double clusterRadius, long nowMs) {
		pruneIgnored(nowMs);
		if (rawCandidates == null || rawCandidates.isEmpty()) {
			return new Selection(null, List.of());
		}

		// Compute cluster sizes (pure O(n^2), n is typically 5..30 Zealots).
		double clusterSq = clusterRadius * clusterRadius;
		int n = rawCandidates.size();
		List<Candidate> enriched = new ArrayList<>(n);
		for (int i = 0; i < n; i++) {
			Candidate a = rawCandidates.get(i);
			int count = 1;
			for (int j = 0; j < n; j++) {
				if (i == j) continue;
				Candidate b = rawCandidates.get(j);
				double dx = a.x() - b.x();
				double dy = a.y() - b.y();
				double dz = a.z() - b.z();
				if (dx * dx + dy * dy + dz * dz <= clusterSq) {
					count++;
				}
			}
			enriched.add(a.withClusterSize(count));
		}

		Candidate best = null;
		double bestScore = -Double.MAX_VALUE;
		for (Candidate c : enriched) {
			if (isIgnored(c.entityId(), nowMs)) {
				continue;
			}
			double score = score(c, playerYaw, currentTargetId, weaponRange);
			if (score > bestScore) {
				bestScore = score;
				best = c;
			}
		}
		return new Selection(best, enriched);
	}

	/**
	 * Higher score = better target.
	 *   1. Special Zealots get highest priority.
	 *   2. Targets inside weapon range with clear LOS beat out-of-range targets.
	 *   3. Within shootable range, 2–3 mob clusters earn a large bounce bonus (maximizing kills/cast).
	 *   4. Closer targets and targets near the current facing yaw are preferred to keep Nest flow smooth.
	 */
	static double score(Candidate c, double playerYaw, int currentTargetId, double weaponRange) {
		double s = 0.0;
		if (c.type() == ZealotType.SPECIAL) {
			s += 400.0;
		}
		boolean shootable = c.lineOfSight() && c.distance() <= weaponRange;
		if (shootable) {
			s += 140.0;
		} else if (c.lineOfSight()) {
			s += 30.0;
		}
		// Bounce cluster value: 1 extra mob = +28, 2 extra mobs (triple kill) = +56.
		int effectiveCluster = Math.min(MAX_BOUNCE_CLUSTER, Math.max(1, c.clusterSize()));
		s += (effectiveCluster - 1) * (shootable ? 28.0 : 14.0);

		// Distance penalty: closer is better.
		s -= c.distance() * 3.0;

		// Yaw alignment preference: flow forward rather than snapping 180° unnecessarily.
		double yawErr = Math.abs(RotationMath.yawDelta(c.yaw(), playerYaw));
		s -= yawErr * 0.22;

		if (c.entityId() == currentTargetId) {
			s += STICKINESS_BONUS;
		}
		return s;
	}

	private void pruneIgnored(long nowMs) {
		if (ignoredUntil.isEmpty()) return;
		for (Iterator<Map.Entry<Integer, Long>> it = ignoredUntil.entrySet().iterator(); it.hasNext(); ) {
			if (nowMs >= it.next().getValue()) {
				it.remove();
			}
		}
	}

	public record Selection(Candidate target, List<Candidate> evaluated) {
	}
}
