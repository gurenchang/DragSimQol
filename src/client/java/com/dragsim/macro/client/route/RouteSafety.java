package com.dragsim.macro.client.route;

import com.dragsim.macro.client.core.MacroLogger;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * World safety and target-block checks for Route Walker.
 * Fails closed on unloaded chunks, missing world/player state, or unexpected world-query errors.
 */
public final class RouteSafety {
	/** 下向きraycastの到達距離。 */
	public static final double DOWN_RAY_DISTANCE = 5.0;
	/** 前方障害物の確認距離。 */
	public static final double AHEAD_CHECK_DISTANCE = 0.9;
	/** ルート最低Yからこの距離以上下に落ちたら落下とみなす。 */
	public static final double FALL_MARGIN_Y = 1.5;

	public enum Safety {
		OK, FLOOR_MISSING, WALL, FELL, UNLOADED, ERROR
	}

	private RouteSafety() {
	}

	/** Pure check: whether playerY has fallen below the lowest node of the route by more than FALL_MARGIN_Y. */
	static boolean hasFallen(double playerY, List<RouteNode> route) {
		if (route == null || route.isEmpty()) {
			return false;
		}
		double routeMinY = Double.POSITIVE_INFINITY;
		for (RouteNode n : route) {
			if (n != null) {
				routeMinY = Math.min(routeMinY, n.y());
			}
		}
		return routeMinY != Double.POSITIVE_INFINITY && playerY < routeMinY - FALL_MARGIN_Y;
	}

	/**
	 * Evaluates physical surroundings around the player along {@code moveYaw}.
	 * Never fails open: missing state/chunks return {@link Safety#UNLOADED}, and unexpected
	 * exceptions log an error and return {@link Safety#ERROR}.
	 */
	public static Safety evaluateSafety(Minecraft mc, List<RouteNode> route, double moveYaw) {
		if (mc == null || mc.player == null || mc.level == null) {
			return Safety.UNLOADED;
		}
		try {
			BlockPos feet = BlockPos.containing(mc.player.position());
			if (!mc.level.isLoaded(feet)) {
				return Safety.UNLOADED;
			}
			// 想定外の落下: ルート高さより大きく下にいる。
			if (hasFallen(mc.player.getY(), route)) {
				return Safety.FELL;
			}
			// 身体空間: 足元と頭上が塞がっていたら壁・障害物として停止。
			BlockPos head = feet.above(1);
			BlockPos below = feet.below(1);
			if (!mc.level.isLoaded(head) || !mc.level.isLoaded(below)) {
				return Safety.UNLOADED;
			}
			if (!isPassable(mc, feet) || !isPassable(mc, head)) {
				// 足元が掘削対象のエンドストーンで埋まっている場合は異常ではないが、
				// 身体が埋まっている時点で前進不能のため停止する。
				return Safety.WALL;
			}
			// 前方の身体空間。目標yawではなく実際の進行方向(制限後のyaw)で確認する。
			double desired = Math.toRadians(moveYaw);
			double ax = mc.player.getX() - Math.sin(desired) * AHEAD_CHECK_DISTANCE;
			double az = mc.player.getZ() + Math.cos(desired) * AHEAD_CHECK_DISTANCE;
			BlockPos aheadFeet = BlockPos.containing(ax, mc.player.getY(), az);
			BlockPos aheadHead = aheadFeet.above(1);
			if (!mc.level.isLoaded(aheadFeet) || !mc.level.isLoaded(aheadHead)) {
				return Safety.UNLOADED;
			}
			if (!isPassable(mc, aheadFeet) || !isPassable(mc, aheadHead)) {
				return Safety.WALL;
			}
			// 支持床: 足元ブロックが空気なら再生待ち候補。
			if (isPassable(mc, below)) {
				return Safety.FLOOR_MISSING;
			}
			return Safety.OK;
		} catch (Exception e) {
			MacroLogger.get().log("MINING_SAFETY_CHECK_FAILED " + e.getClass().getSimpleName()
					+ ": " + e.getMessage());
			return Safety.ERROR;
		}
	}

	/** Returns whether a loaded block position has an empty collision shape. Fails closed on null inputs. */
	public static boolean isPassable(Minecraft mc, BlockPos pos) {
		if (mc == null || mc.level == null || pos == null) {
			return false;
		}
		var state = mc.level.getBlockState(pos);
		if (state.isAir()) {
			return true;
		}
		return state.getCollisionShape(mc.level, pos).isEmpty();
	}

	/** 真下の標準照準に相当するraycastがEND_STONEかを判定する。異常時はfalse(安全側)。 */
	public static boolean isEndStoneBelow(Minecraft mc) {
		if (mc == null || mc.player == null || mc.level == null) {
			return false;
		}
		try {
			Vec3 eye = mc.player.getEyePosition();
			Vec3 down = new Vec3(eye.x, eye.y - DOWN_RAY_DISTANCE, eye.z);
			BlockHitResult hit = mc.level.clip(new ClipContext(
					eye, down, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
			if (hit.getType() != HitResult.Type.BLOCK) {
				return false;
			}
			return mc.level.getBlockState(hit.getBlockPos()).is(Blocks.END_STONE);
		} catch (Exception e) {
			return false;
		}
	}
}
