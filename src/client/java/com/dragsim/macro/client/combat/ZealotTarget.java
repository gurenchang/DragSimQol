package com.dragsim.macro.client.combat;

import com.dragsim.macro.client.combat.ZealotType.ParsedName;
import com.dragsim.macro.client.core.RotationMath;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Snapshot of a scanned Zealot candidate and world scanning utilities.
 * Keeps pure candidate data decoupled from live Minecraft entities for unit testing.
 */
public final class ZealotTarget {
	/** Organic torso-to-upper-chest aim band (breaks the fixed 0.56 * 2.9 == 1.624 == eyeHeight 0.0° pitch spike). */
	private static final double MIN_AIM_HEIGHT_FRACTION = 0.42;
	private static final double MAX_AIM_HEIGHT_FRACTION = 0.72;
	/** Linear clearance tolerance so grass/edges right next to the mob don't count as wall occlusion. */
	private static final double LOS_MARGIN = 0.65;
	/** Exclude mobs almost directly overhead/underfoot that lie outside natural aim pitch bounds. */
	static final double MAX_CANDIDATE_PITCH_DEG = 50.0;

	private ZealotTarget() {
	}

	public record Candidate(
			int entityId,
			ZealotType type,
			double x,
			double y,
			double z,
			double aimY,
			double distance,
			double horizontalDist,
			double yaw,
			double pitch,
			boolean lineOfSight,
			int clusterSize,
			int currentHp,
			int maxHp,
			double vx,
			double vz) {

		public Candidate(int entityId, ZealotType type, double x, double y, double z, double aimY,
				double distance, double horizontalDist, double yaw, double pitch,
				boolean lineOfSight, int clusterSize) {
			this(entityId, type, x, y, z, aimY, distance, horizontalDist, yaw, pitch,
					lineOfSight, clusterSize, -1, -1, 0.0, 0.0);
		}

		public Candidate(int entityId, ZealotType type, double x, double y, double z, double aimY,
				double distance, double horizontalDist, double yaw, double pitch,
				boolean lineOfSight, int clusterSize, int currentHp, int maxHp) {
			this(entityId, type, x, y, z, aimY, distance, horizontalDist, yaw, pitch,
					lineOfSight, clusterSize, currentHp, maxHp, 0.0, 0.0);
		}

		public Candidate withClusterSize(int size) {
			return new Candidate(entityId, type, x, y, z, aimY, distance, horizontalDist,
					yaw, pitch, lineOfSight, size, currentHp, maxHp, vx, vz);
		}

		public boolean hasHp() {
			return currentHp >= 0 && maxHp > 0;
		}
	}

	/** Deterministic per-entity aim-height fraction in [0.42, 0.72] to avoid robotic flat-0° pitch distribution. */
	static double aimHeightFraction(int entityId) {
		int h = entityId * 0x9E3779B9;
		h ^= (h >>> 16);
		double unit = (h & 0xFFFF) / 65535.0;
		return MIN_AIM_HEIGHT_FRACTION + unit * (MAX_AIM_HEIGHT_FRACTION - MIN_AIM_HEIGHT_FRACTION);
	}

	/** Scans the client world for alive matching Zealots (direct straight-line aim for right-click abilities). */
	public static List<Candidate> scan(Minecraft mc, ZealotSettings settings) {
		return scan(mc, settings, false);
	}

	/**
	 * Scans the client world for alive matching Zealots within range, Y-band, and reachable pitch.
	 * When {@code shortbowMode} is {@code true} (Death Bow), solves exact arrow ballistics + target
	 * velocity lead and verifies curved parabolic arc clearance.
	 */
	public static List<Candidate> scan(Minecraft mc, ZealotSettings settings, boolean shortbowMode) {
		List<Candidate> out = new ArrayList<>();
		if (mc == null || mc.player == null || mc.level == null) {
			return out;
		}
		LocalPlayer player = mc.player;
		ClientLevel level = mc.level;
		Vec3 eye = player.getEyePosition();
		double px = player.getX();
		double py = player.getY();
		double pz = player.getZ();
		double maxRange = settings.getScanRange();
		double maxRangeSq = maxRange * maxRange;
		double maxYDiff = settings.getMaxYDiff();

		for (Entity entity : level.entitiesForRendering()) {
			if (entity == null || !entity.isAlive() || entity.getType() != EntityType.ENDERMAN) {
				continue;
			}
			double ex = entity.getX();
			double ey = entity.getY();
			double ez = entity.getZ();
			if (Math.abs(ey - py) > maxYDiff) {
				continue;
			}
			double dx = ex - px;
			double dyFeet = ey - py;
			double dz = ez - pz;
			double distSq = dx * dx + dyFeet * dyFeet + dz * dz;
			if (distSq > maxRangeSq) {
				continue;
			}
			ParsedName parsed = identifyDetails(entity);
			if (parsed == null || !settings.isTargetEnabled(parsed.type())) {
				continue;
			}
			AABB box = entity.getBoundingBox();
			double aimY = box.minY + (box.maxY - box.minY) * aimHeightFraction(entity.getId());
			Vec3 aimPos = new Vec3(ex, aimY, ez);
			double adx = ex - eye.x;
			double ady = aimY - eye.y;
			double adz = ez - eye.z;
			double horiz = Math.hypot(adx, adz);
			double dist = Math.sqrt(distSq);
			double evx = entity.getX() - entity.xo;
			double evz = entity.getZ() - entity.zo;
			// Reject huge 1-tick jumps (teleport/spawn) as zero velocity
			if (Math.hypot(evx, evz) > 0.65) {
				evx = 0.0;
				evz = 0.0;
			}

			double yaw;
			double pitch;
			boolean los;
			if (shortbowMode) {
				ZealotBallistics.AimSolution sol = ZealotBallistics.solveArrowAim(
						eye.x, eye.y, eye.z, ex, aimY, ez, evx, evz);
				yaw = sol.yawDeg();
				pitch = sol.pitchDeg();
				if (Math.abs(pitch) > MAX_CANDIDATE_PITCH_DEG) {
					continue;
				}
				los = ZealotBallistics.hasBallisticClearance(level, player, eye, sol, dist);
			} else {
				yaw = RotationMath.wrapDegrees(RotationMath.targetYaw(adx, adz));
				pitch = RotationMath.targetPitch(ady, horiz);
				if (Math.abs(pitch) > MAX_CANDIDATE_PITCH_DEG) {
					continue;
				}
				los = hasLineOfSight(level, player, eye, aimPos);
			}
			out.add(new Candidate(entity.getId(), parsed.type(), ex, ey, ez, aimY, dist, horiz,
					yaw, pitch, los, 1, parsed.currentHp(), parsed.maxHp(), evx, evz));
		}
		return out;
	}

	/** Identifies a Zealot from its custom or display name; null if not a Zealot. */
	public static ZealotType identify(Entity entity) {
		ParsedName details = identifyDetails(entity);
		return details != null ? details.type() : null;
	}

	/** Identifies a Zealot and its parsed HP from custom or display name; null if not a Zealot. */
	public static ParsedName identifyDetails(Entity entity) {
		if (entity == null || entity.getType() != EntityType.ENDERMAN) {
			return null;
		}
		Component custom = entity.getCustomName();
		if (custom != null) {
			ParsedName p = ZealotType.parseDetails(custom.getString());
			if (p != null) return p;
		}
		Component display = entity.getDisplayName();
		return display != null ? ZealotType.parseDetails(display.getString()) : null;
	}

	/** Collider raycast from player eye to target aim point. */
	public static boolean hasLineOfSight(ClientLevel level, LocalPlayer player, Vec3 eye, Vec3 aimPos) {
		HitResult hit = level.clip(new ClipContext(
				eye, aimPos, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
		if (hit.getType() == HitResult.Type.MISS) {
			return true;
		}
		return eye.distanceTo(hit.getLocation()) >= eye.distanceTo(aimPos) - LOS_MARGIN;
	}
}
