package com.dragsim.macro.client.mining;

import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.RotationMath;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/**
 * Target scanning, VoxelShape aim-point extraction, ray validation, reach/occlusion checks,
 * in-block drift geometry, and near-side landing point selection for the Mining Bot.
 */
final class MiningBotScanner {
	record Candidate(BlockPos pos, Vec3 anchor, Vec3 aim, Direction face, AABB driftBounds,
			double yaw, double pitch, double angularDistance, double distanceSqr) {
	}

	/** Crosshair clearance kept around an aim point, in blocks across the line of sight (see clearShot). */
	static final double AIM_CLEARANCE = 0.05;
	private static final Vec3 UP_AXIS = new Vec3(0, 1, 0);
	private static final Vec3 X_AXIS = new Vec3(1, 0, 0);

	private final MiningBotSettings settings;
	private final MiningBotRotation rotation;
	private final MiningBotTargetOrder targetOrder;
	private final MiningBotTimeoutPolicy<BlockPos> timeoutPolicy;
	private final Set<BlockPos> waiting;
	private final MiningBotAttemptLedger attempts;
	private final Random landingRandom = new Random();

	MiningBotScanner(MiningBotSettings settings, MiningBotRotation rotation,
			MiningBotTargetOrder targetOrder, MiningBotTimeoutPolicy<BlockPos> timeoutPolicy,
			Set<BlockPos> waiting, MiningBotAttemptLedger attempts) {
		this.settings = settings;
		this.rotation = rotation;
		this.targetOrder = targetOrder;
		this.timeoutPolicy = timeoutPolicy;
		this.waiting = waiting;
		this.attempts = attempts;
	}

	List<Candidate> scan(Minecraft mc) {
		double reach = mc.player.blockInteractionRange();
		int radius = Math.min(7, (int) Math.ceil(reach) + 1);
		BlockPos eyeBlock = BlockPos.containing(mc.player.getEyePosition());
		List<Candidate> result = new ArrayList<>();
		for (int x = -radius; x <= radius; x++) {
			for (int y = -radius; y <= radius; y++) {
				for (int z = -radius; z <= radius; z++) {
					BlockPos pos = eyeBlock.offset(x, y, z);
					Candidate c = candidateFor(mc, pos);
					if (c != null) result.add(c);
				}
			}
		}
		result.sort(Comparator.comparingDouble(Candidate::angularDistance)
				.thenComparingDouble(Candidate::distanceSqr)
				.thenComparingInt(c -> c.pos().getX())
				.thenComparingInt(c -> c.pos().getY())
				.thenComparingInt(c -> c.pos().getZ()));
		if (!settings.isTargetHabitsEnabled()) return result;
		return targetOrder.order(result, c -> RotationMath.yawDelta(c.yaw(), rotation.yaw()),
				c -> c.pitch() - rotation.pitch());
	}

	/** Candidates reordered by MiningBotAreaAvoid; {@code alsoBreaking} is a block about to be left early (nullable). */
	List<Candidate> avoidAreaBreaks(List<Candidate> ordered, BlockPos alsoBreaking) {
		if (!settings.isAreaBreakAvoidEnabled() || ordered.isEmpty()) return ordered;
		List<BlockPos> breaking = attempts.earlyPositions();
		if (alsoBreaking != null) breaking.add(alsoBreaking);
		if (breaking.isEmpty()) return ordered;
		List<Candidate> result = MiningBotAreaAvoid.order(ordered, c -> breaking.stream().anyMatch(b ->
				MiningBotAreaAvoid.adjacent(c.pos().getX() - b.getX(), c.pos().getY() - b.getY(), c.pos().getZ() - b.getZ())),
				Candidate::angularDistance);
		if (result != ordered) {
			MacroLogger.get().detail(String.format(Locale.ROOT, "MINING_BOT_AREA_AVOID skipped=%s took=%s extraDeg=%.1f",
					ordered.getFirst().pos().toShortString(), result.getFirst().pos().toShortString(),
					result.getFirst().angularDistance() - ordered.getFirst().angularDistance()));
		}
		return result;
	}

	/** Replaces the candidate's fixed point with a near-side landing point, if that one is reachable too. */
	Candidate landOn(Minecraft mc, Candidate candidate) {
		Vec3 eye = mc.player.getEyePosition();
		BlockHitResult hit = mc.level.clip(new ClipContext(eye, candidate.aim(),
				ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
		if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(candidate.pos())) return candidate;
		BlockState state = mc.level.getBlockState(candidate.pos());
		AABB bounds = boundsContaining(state, mc, candidate.pos(),
				hit.getLocation().subtract(new Vec3(hit.getDirection().getStepX(), hit.getDirection().getStepY(),
						hit.getDirection().getStepZ()).scale(1.0e-3)));
		if (bounds == null) return candidate;
		Vec3 view = Vec3.directionFromRotation((float) rotation.pitch(), (float) rotation.yaw());
		Vec3 point = MiningBotLandingPoint.pick(landingRandom, eye, view, hit.getLocation(), hit.getDirection(), bounds);
		Candidate landed = refreshTarget(mc, new Candidate(candidate.pos(), point, point, hit.getDirection(), bounds,
				candidate.yaw(), candidate.pitch(), candidate.angularDistance(), candidate.distanceSqr()), point);
		return landed != null ? landed : candidate;
	}

	Candidate candidateFor(Minecraft mc, BlockPos pos) {
		if (timeoutPolicy.excluded(pos, MacroClock.nowMs()) || waiting.contains(pos)) return null;
		MiningBotAttemptLedger.Attempt attempt = attempts.get(pos);
		if (attempt != null && attempt.kind() == MiningBotAttemptLedger.Kind.EARLY) return null;
		BlockState state = targetStateInRange(mc, pos);
		if (state == null) return null;
		Vec3 eye = mc.player.getEyePosition();
		List<AABB> boxes = state.getShape(mc.level, pos, CollisionContext.of(mc.player)).toAabbs();
		Candidate best = null;
		for (Vec3 aim : aimPointsForBoxes(boxes, pos)) {
			BlockHitResult hit = validateAimRay(mc, eye, pos, aim);
			if (hit == null) continue;
			AABB driftBounds = boundsContaining(boxes, pos, aim);
			if (driftBounds == null) continue;
			Candidate c = buildCandidate(pos.immutable(), aim, aim, hit.getDirection(), driftBounds,
					eye, hit.getLocation());
			if (best == null || c.angularDistance() < best.angularDistance()) best = c;
		}
		return best;
	}

	/** Keep the selected face point fixed while mining; only eye position and angles are refreshed. */
	Candidate refreshTarget(Minecraft mc, Candidate selected, Vec3 desiredAim) {
		BlockPos pos = selected.pos();
		if (targetStateInRange(mc, pos) == null) return null;
		Vec3 eye = mc.player.getEyePosition();
		if (validateAimRay(mc, eye, pos, desiredAim) == null) return null;
		return buildCandidate(pos, selected.anchor(), desiredAim, selected.face(), selected.driftBounds(),
				eye, desiredAim);
	}

	boolean actualHitMatches(Minecraft mc, BlockPos expected) {
		if (mc.crosshairPickEntity != null
				|| !(mc.hitResult instanceof BlockHitResult hit)
				|| hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(expected)) return false;
		MiningBotTarget selected = settings.getTarget();
		return selected != null
				&& selected.matches(mc.level.getBlockState(expected))
				&& mc.player.isWithinBlockInteractionRange(expected, 0.0)
				&& withinActualReach(mc, mc.player.getEyePosition(), hit.getLocation())
				&& selected.isSuitableTool(mc.player.getMainHandItem());
	}

	private BlockState targetStateInRange(Minecraft mc, BlockPos pos) {
		if (!mc.level.isLoaded(pos)) return null;
		BlockState state = mc.level.getBlockState(pos);
		MiningBotTarget selected = settings.getTarget();
		if (selected == null || !selected.matches(state)
				|| !mc.player.isWithinBlockInteractionRange(pos, 0.0)) return null;
		return state;
	}

	private BlockHitResult validateAimRay(Minecraft mc, Vec3 eye, BlockPos pos, Vec3 aim) {
		BlockHitResult hit = mc.level.clip(new ClipContext(eye, aim,
				ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
		if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)) return null;
		if (!withinActualReach(mc, eye, hit.getLocation())) return null;
		if (entityOccludes(mc, eye, hit.getLocation())) return null;
		if (!clearShot(mc, eye, aim, pos)) return null;
		return hit;
	}

	private Candidate buildCandidate(BlockPos pos, Vec3 anchor, Vec3 aim, Direction face,
			AABB driftBounds, Vec3 eye, Vec3 lookPoint) {
		Vec3 delta = lookPoint.subtract(eye);
		double yaw = RotationMath.wrapDegrees(RotationMath.targetYaw(delta.x, delta.z));
		double pitch = RotationMath.targetPitch(delta.y, Math.hypot(delta.x, delta.z));
		double angular = RotationMath.rotationDifference(
				RotationMath.yawDelta(yaw, rotation.yaw()), pitch - rotation.pitch());
		return new Candidate(pos, anchor, aim, face, driftBounds, yaw, pitch,
				angular, eye.distanceToSqr(lookPoint));
	}

	private static AABB boundsContaining(BlockState state, Minecraft mc, BlockPos pos, Vec3 point) {
		return boundsContaining(state.getShape(mc.level, pos, CollisionContext.of(mc.player)).toAabbs(), pos, point);
	}

	private static AABB boundsContaining(List<AABB> boxes, BlockPos pos, Vec3 point) {
		for (AABB local : boxes) {
			AABB world = local.move(pos.getX(), pos.getY(), pos.getZ());
			if (world.contains(point)) return world;
		}
		return null;
	}

	/** Package-visible for geometry tests. Shape boxes use block-local 0..1 coordinates. */
	static List<Vec3> aimPointsForBoxes(List<AABB> boxes, BlockPos pos) {
		final double inset = 1.0e-4;
		List<Vec3> points = new ArrayList<>(boxes.size() * 7);
		for (AABB box : boxes) {
			double minX = Math.min(box.maxX, box.minX + inset);
			double maxX = Math.max(box.minX, box.maxX - inset);
			double minY = Math.min(box.maxY, box.minY + inset);
			double maxY = Math.max(box.minY, box.maxY - inset);
			double minZ = Math.min(box.maxZ, box.minZ + inset);
			double maxZ = Math.max(box.minZ, box.maxZ - inset);
			double cx = (box.minX + box.maxX) * 0.5;
			double cy = (box.minY + box.maxY) * 0.5;
			double cz = (box.minZ + box.maxZ) * 0.5;
			points.add(new Vec3(pos.getX() + cx, pos.getY() + cy, pos.getZ() + cz));
			points.add(new Vec3(pos.getX() + minX, pos.getY() + cy, pos.getZ() + cz));
			points.add(new Vec3(pos.getX() + maxX, pos.getY() + cy, pos.getZ() + cz));
			points.add(new Vec3(pos.getX() + cx, pos.getY() + minY, pos.getZ() + cz));
			points.add(new Vec3(pos.getX() + cx, pos.getY() + maxY, pos.getZ() + cz));
			points.add(new Vec3(pos.getX() + cx, pos.getY() + cy, pos.getZ() + minZ));
			points.add(new Vec3(pos.getX() + cx, pos.getY() + cy, pos.getZ() + maxZ));
		}
		return points;
	}

	static Vec3 driftPoint(Vec3 anchor, Direction face, AABB bounds, MiningBotAimDrift.Offset offset) {
		double x = anchor.x;
		double y = anchor.y;
		double z = anchor.z;
		switch (face.getAxis()) {
			case X -> { y += offset.u(); z += offset.v(); }
			case Y -> { x += offset.u(); z += offset.v(); }
			case Z -> { x += offset.u(); y += offset.v(); }
		}
		double inset = 1.0e-4;
		x = RotationMath.clamp(x, bounds.minX + inset, bounds.maxX - inset);
		y = RotationMath.clamp(y, bounds.minY + inset, bounds.maxY - inset);
		z = RotationMath.clamp(z, bounds.minZ + inset, bounds.maxZ - inset);
		return new Vec3(x, y, z);
	}

	/**
	 * Rays {@link #AIM_CLEARANCE} to each side of the aim point must hit the target first too. A point just past
	 * the edge of a mined-out bedrock block in front passes the single clip, while the real crosshair (half a mouse
	 * step, drift lag) lands on the bedrock and mines nothing until the timeout (2026-10-29, Amethyst).
	 */
	private static boolean clearShot(Minecraft mc, Vec3 eye, Vec3 aim, BlockPos pos) {
		Vec3 base = aim.subtract(eye);
		double len = base.length();
		if (len < 1.0e-6) return false;
		Vec3 dir = base.scale(1.0 / len);
		Vec3 side = dir.cross(Math.abs(dir.y) < 0.99 ? UP_AXIS : X_AXIS).normalize();
		Vec3 up = side.cross(dir).normalize();
		double extendScale = 1.0 + 0.5 / len;
		return hitsTargetRay(mc, eye, base, side, AIM_CLEARANCE, extendScale, pos)
				&& hitsTargetRay(mc, eye, base, side, -AIM_CLEARANCE, extendScale, pos)
				&& hitsTargetRay(mc, eye, base, up, AIM_CLEARANCE, extendScale, pos)
				&& hitsTargetRay(mc, eye, base, up, -AIM_CLEARANCE, extendScale, pos);
	}

	private static boolean hitsTargetRay(Minecraft mc, Vec3 eye, Vec3 base, Vec3 axis,
			double signedClearance, double extendScale, BlockPos pos) {
		// Past the point by half a block, so a ray that misses the target's edge still reports what it hits.
		Vec3 end = new Vec3(
				eye.x + (base.x + axis.x * signedClearance) * extendScale,
				eye.y + (base.y + axis.y * signedClearance) * extendScale,
				eye.z + (base.z + axis.z * signedClearance) * extendScale);
		BlockHitResult hit = mc.level.clip(new ClipContext(eye, end,
				ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
		return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos);
	}

	private static boolean entityOccludes(Minecraft mc, Vec3 from, Vec3 to) {
		Vec3 delta = to.subtract(from);
		AABB search = mc.player.getBoundingBox().expandTowards(delta).inflate(1.0);
		var hit = ProjectileUtil.getEntityHitResult(mc.level, mc.player, from, to, search,
				entity -> !entity.isSpectator() && entity.isPickable(), 0.0F);
		return hit != null && from.distanceToSqr(hit.getLocation()) < from.distanceToSqr(to);
	}

	static boolean withinActualReach(Minecraft mc, Vec3 eye, Vec3 hit) {
		double reach = mc.player.blockInteractionRange();
		return withinReach(eye.distanceToSqr(hit), reach);
	}

	static boolean withinReach(double distanceSqr, double reach) {
		return Double.isFinite(distanceSqr) && Double.isFinite(reach) && reach >= 0.0
				&& distanceSqr <= reach * reach + 1.0e-7;
	}
}
