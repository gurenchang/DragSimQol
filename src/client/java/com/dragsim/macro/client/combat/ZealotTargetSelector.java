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
	/** Flower of Truth hits up to 3 mobs per cast; Death Bow bounces to 8 extra enemies (9 total). */
	static final int DEFAULT_MAX_BOUNCE_CLUSTER = 3;
	static final int DEATH_BOW_MAX_BOUNCE_CLUSTER = 9;
	/** Temporary ignore duration when a target cannot be killed or reached. */
	static final long DEFAULT_IGNORE_MS = 3_000L;
	/** Bonus keeping the current target so the bot doesn't oscillate between equal Zealots. */
	private static final double STICKINESS_BONUS = 22.0;
	/** Soft score penalty applied briefly after lethal-expected shots so Death Bow cycles to the next live pack. */
	private static final double SOFT_DEPRIORITIZE_PENALTY = 95.0;

	private final Map<Integer, Long> ignoredUntil = new HashMap<>();
	private final Map<Integer, Long> softCooldownUntil = new HashMap<>();

	public void reset() {
		ignoredUntil.clear();
		softCooldownUntil.clear();
	}

	public void ignore(int entityId, long nowMs) {
		ignore(entityId, nowMs, DEFAULT_IGNORE_MS);
	}

	public void ignore(int entityId, long nowMs, long durationMs) {
		ignoredUntil.put(entityId, nowMs + Math.max(500L, durationMs));
	}

	/**
	 * Temporarily lowers priority of a mob that already has lethal arrows in flight,
	 * letting another shootable pack win while still falling back to it if no other target is shootable.
	 */
	public void softDeprioritize(int entityId, long nowMs, long durationMs) {
		softCooldownUntil.put(entityId, nowMs + Math.max(150L, durationMs));
	}

	public boolean isSoftDeprioritized(int entityId, long nowMs) {
		Long until = softCooldownUntil.get(entityId);
		return until != null && nowMs < until;
	}

	public boolean isIgnored(int entityId, long nowMs) {
		Long until = ignoredUntil.get(entityId);
		return until != null && nowMs < until;
	}

	/**
	 * Annotates every candidate with its cluster size (1 + neighbors within {@code clusterRadius})
	 * and picks the best non-ignored target (default 3-mob FoT bounce cap).
	 */
	public Selection select(List<Candidate> rawCandidates, double playerYaw, int currentTargetId,
			double weaponRange, double clusterRadius, long nowMs) {
		return select(rawCandidates, playerYaw, currentTargetId, weaponRange, clusterRadius,
				DEFAULT_MAX_BOUNCE_CLUSTER, nowMs);
	}

	/**
	 * Cluster-aware target selector supporting custom bounce caps (3 for FoT, 9 for Death Bow).
	 */
	public Selection select(List<Candidate> rawCandidates, double playerYaw, int currentTargetId,
			double weaponRange, double clusterRadius, int maxBounceCluster, long nowMs) {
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

		int bounceCap = Math.max(1, maxBounceCluster);
		Candidate best = null;
		double bestScore = -Double.MAX_VALUE;
		for (Candidate c : enriched) {
			if (isIgnored(c.entityId(), nowMs)) {
				continue;
			}
			boolean softDep = isSoftDeprioritized(c.entityId(), nowMs);
			double score = score(c, playerYaw, softDep ? -1 : currentTargetId, weaponRange, bounceCap);
			if (softDep) {
				score -= SOFT_DEPRIORITIZE_PENALTY;
			}
			if (score > bestScore) {
				bestScore = score;
				best = c;
			}
		}
		return new Selection(best, enriched);
	}

	static double score(Candidate c, double playerYaw, int currentTargetId, double weaponRange) {
		return score(c, playerYaw, currentTargetId, weaponRange, DEFAULT_MAX_BOUNCE_CLUSTER);
	}

	/**
	 * Higher score = better target.
	 *   1. Special Zealots get highest priority.
	 *   2. Targets inside weapon range with clear LOS beat out-of-range targets.
	 *   3. Within shootable range, multi-mob clusters earn a large bounce bonus (3-cap for FoT, 9-cap for Death Bow).
	 *   4. Closer targets and targets near the current facing yaw are preferred to keep Nest/Bruiser flow smooth.
	 */
	static double score(Candidate c, double playerYaw, int currentTargetId, double weaponRange, int maxBounceCluster) {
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
		// Bounce cluster value: first 2 extra mobs full weight, extra Death Bow bounces (4..9) tapered weight.
		int extraMobs = Math.min(maxBounceCluster, Math.max(1, c.clusterSize())) - 1;
		int primaryExtra = Math.min(2, extraMobs);
		int extendedExtra = Math.max(0, extraMobs - 2);
		double perPrimary = shootable ? 28.0 : 14.0;
		double perExtended = shootable ? 16.0 : 8.0;
		s += primaryExtra * perPrimary + extendedExtra * perExtended;

		// Distance penalty: softer in long-range multi-bounce Death Bow mode so dense distant packs shine.
		double distWeight = maxBounceCluster > DEFAULT_MAX_BOUNCE_CLUSTER ? 2.0 : 3.0;
		s -= c.distance() * distWeight;

		// Yaw alignment preference: flow forward rather than snapping 180° unnecessarily.
		double yawErr = Math.abs(RotationMath.yawDelta(c.yaw(), playerYaw));
		s -= yawErr * 0.22;

		if (c.entityId() == currentTargetId) {
			s += STICKINESS_BONUS;
		}
		return s;
	}

	private void pruneIgnored(long nowMs) {
		if (!ignoredUntil.isEmpty()) {
			for (Iterator<Map.Entry<Integer, Long>> it = ignoredUntil.entrySet().iterator(); it.hasNext(); ) {
				if (nowMs >= it.next().getValue()) {
					it.remove();
				}
			}
		}
		if (!softCooldownUntil.isEmpty()) {
			for (Iterator<Map.Entry<Integer, Long>> it = softCooldownUntil.entrySet().iterator(); it.hasNext(); ) {
				if (nowMs >= it.next().getValue()) {
					it.remove();
				}
			}
		}
	}

	public record Selection(Candidate target, List<Candidate> evaluated) {
	}
}
