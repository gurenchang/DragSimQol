package com.dragsim.macro.client.combat;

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
	/** Chest-height fraction of the entity bounding box (matches observed Flower of Truth hit height). */
	private static final double AIM_HEIGHT_FRACTION = 0.56;
	/** Linear clearance tolerance so grass/edges right next to the mob don't count as wall occlusion. */
	private static final double LOS_MARGIN = 0.65;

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
			int clusterSize) {

		public Candidate withClusterSize(int size) {
			return new Candidate(entityId, type, x, y, z, aimY, distance, horizontalDist,
					yaw, pitch, lineOfSight, size);
		}
	}

	/** Scans the client world for alive matching Zealots within range and Y-band. */
	public static List<Candidate> scan(Minecraft mc, ZealotSettings settings) {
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
			ZealotType type = identify(entity);
			if (type == null || !settings.isTargetEnabled(type)) {
				continue;
			}
			AABB box = entity.getBoundingBox();
			double aimY = box.minY + (box.maxY - box.minY) * AIM_HEIGHT_FRACTION;
			Vec3 aimPos = new Vec3(ex, aimY, ez);
			double adx = ex - eye.x;
			double ady = aimY - eye.y;
			double adz = ez - eye.z;
			double horiz = Math.hypot(adx, adz);
			double dist = Math.sqrt(distSq);
			double yaw = RotationMath.wrapDegrees(RotationMath.targetYaw(adx, adz));
			double pitch = RotationMath.targetPitch(ady, horiz);
			boolean los = hasLineOfSight(level, player, eye, aimPos);
			out.add(new Candidate(entity.getId(), type, ex, ey, ez, aimY, dist, horiz, yaw, pitch, los, 1));
		}
		return out;
	}

	/** Identifies a Zealot from its custom or display name; null if not a Zealot. */
	public static ZealotType identify(Entity entity) {
		if (entity == null || entity.getType() != EntityType.ENDERMAN) {
			return null;
		}
		Component custom = entity.getCustomName();
		if (custom != null) {
			ZealotType t = ZealotType.parse(custom.getString());
			if (t != null) return t;
		}
		Component display = entity.getDisplayName();
		return display != null ? ZealotType.parse(display.getString()) : null;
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
