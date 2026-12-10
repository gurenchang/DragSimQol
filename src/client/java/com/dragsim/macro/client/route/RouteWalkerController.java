package com.dragsim.macro.client.route;

import com.dragsim.macro.client.alert.AlertMonitor;
import com.dragsim.macro.client.core.AutomationCoordinator;
import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.MacroNotifications;
import com.dragsim.macro.client.core.MiningCameraSmoothing;
import com.dragsim.macro.client.core.MiningRotationController;
import com.dragsim.macro.client.core.PhysicalInput;
import com.dragsim.macro.client.core.RotationMath;
import com.dragsim.macro.client.core.StopInertia;
import com.dragsim.macro.client.core.StopReasons;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.item.ItemStack;

/**
 * エンドストーン採掘マクロの状態管理(Minecraft接続層)。
 * 純粋ロジックは RouteFollower / RouteWalkerInputSession / RouteWalkerToolPolicy / RouteSafety に委譲する。
 *
 * 入力は標準KeyMapping経路(keyAttack/keyUp/keyDown/keyLeft/keyRight/keySprint)のみを使い、
 * clickキューの連打・直接の破壊API・独自パケットは使わない。
 * tick基準で回転・ノード進行を更新し、render callbackだけに依存しない。
 *
 * 更新は1 client tickにつき1回。経路・角度・角速度・タイマーを進める
 * {@link #tickEnd} (END_CLIENT_TICK専用)と、入力の直前検証・再適用だけを行う
 * {@link #refreshAfterHotbar} (hotbarフック等、何度呼ばれても時間を進めない)に分離する。
 */
public final class RouteWalkerController {
	private static RouteWalkerController instance;

	/** 再生待ちの上限(tick)。 */
	public static final int REGEN_WAIT_MAX_TICKS = 40;
	/** 下向きraycastの到達距離。 */
	public static final double DOWN_RAY_DISTANCE = RouteSafety.DOWN_RAY_DISTANCE;
	/** 前方障害物の確認距離。 */
	public static final double AHEAD_CHECK_DISTANCE = RouteSafety.AHEAD_CHECK_DISTANCE;

	/** 前進を再開するyaw誤差(deg)。停止側はYAW_PAUSE_DEGでヒステリシスを持たせる。 */
	public static final double YAW_RESUME_DEG = 15.0;
	public static final double YAW_PAUSE_DEG = 20.0;

	private final List<RouteNode> route = new ArrayList<>();
	private volatile List<RouteNode> activeRoute = List.of();
	private final RouteFollower follower = new RouteFollower();
	private final RouteWalkerInputSession session = new RouteWalkerInputSession();
	private final RouteWalkerInputSession.Input sessionInput = new RouteWalkerInputSession.Input() {
		@Override
		public boolean physicalAttackDown() {
			return physicalDown(mc -> mc.options.keyAttack);
		}

		@Override
		public boolean physicalForwardDown() {
			return physicalDown(mc -> mc.options.keyUp);
		}

		@Override
		public boolean physicalBackwardDown() {
			return physicalDown(mc -> mc.options.keyDown);
		}

		@Override
		public boolean physicalLeftDown() {
			return physicalDown(mc -> mc.options.keyLeft);
		}

		@Override
		public boolean physicalRightDown() {
			return physicalDown(mc -> mc.options.keyRight);
		}

		@Override
		public boolean physicalSprintDown() {
			return physicalDown(mc -> mc.options.keySprint);
		}

		@Override
		public void setAttackDown(boolean down) {
			setKeyDown(mc -> mc.options.keyAttack, down);
		}

		@Override
		public void setForwardDown(boolean down) {
			setKeyDown(mc -> mc.options.keyUp, down);
		}

		@Override
		public void setBackwardDown(boolean down) {
			setKeyDown(mc -> mc.options.keyDown, down);
		}

		@Override
		public void setLeftDown(boolean down) {
			setKeyDown(mc -> mc.options.keyLeft, down);
		}

		@Override
		public void setRightDown(boolean down) {
			setKeyDown(mc -> mc.options.keyRight, down);
		}

		@Override
		public void setSprintDown(boolean down) {
			setKeyDown(mc -> mc.options.keySprint, down);
		}
	};

	private volatile boolean active;
	private volatile boolean joining;
	private volatile String stopReason = "-";
	private String worldId = "";
	private String dimension = "";
	private RouteWalkerToolPolicy.ToolState startTool;
	private int regenWaitTicks;
	private double lastAppliedYaw;
	private double lastAppliedPitch = 90.0;
	private boolean aligned;
	private RouteWalkerInputSession.Want lastWant = RouteWalkerInputSession.Want.none();
	private long routeVersion;
	private final RouteWalkerSettings settings = new RouteWalkerSettings();
	private final MiningRotationController rotation = new MiningRotationController();
	/** Runtime session identity; saved route metadata never gates route use. */
	private Object sessionPlayer;
	private Object sessionLevel;

	public RouteWalkerController() {
		instance = this;
		settings.load();
		RouteFile.LoadedRoute loaded = RouteFile.load();
		if (!loaded.parseFailed()) {
			route.addAll(loaded.nodes());
			worldId = loaded.worldId();
			dimension = loaded.dimension();
		} else if (!loaded.errors().isEmpty()) {
			MacroLogger.get().log("MINING_ROUTE_LOAD_FAILED " + String.join("; ", loaded.errors()));
		}
	}

	public RouteWalkerSettings getSettings() {
		return settings;
	}

	/** 描画用の不変snapshot。route変更時のみversionが進む。 */
	public record RouteView(List<RouteNode> nodes, String worldId, String dimension,
			int targetIndex, boolean active, boolean joining, long version) {
	}

	public synchronized RouteView routeView() {
		return new RouteView(List.copyOf(route), worldId, dimension,
				active ? follower.getTargetIndex() : -1, active, joining, routeVersion);
	}

	public static RouteWalkerController get() {
		return instance;
	}

	/** 自動ポーズ抑止。再生待ちでAttack一時解除中も有効セッションなら抑止する。 */
	public static boolean shouldSuppressInactivePause(Minecraft mc) {
		RouteWalkerController c = instance;
		return c != null && c.active && c.sessionAlive(mc);
	}

	private boolean sessionAlive(Minecraft mc) {
		if (!active || mc == null || mc.player == null || mc.level == null) {
			return false;
		}
		if (sessionPlayer != null && mc.player != sessionPlayer) {
			return false;
		}
		if (sessionLevel != null && mc.level != sessionLevel) {
			return false;
		}
		if (!mc.player.isAlive() || mc.player.isDeadOrDying()) {
			return false;
		}
		return mc.screen == null;
	}

	// ==== ルート編集 ====

	public synchronized List<RouteNode> routeSnapshot() {
		return RouteStore.copyOf(route);
	}

	public synchronized int nodeCount() {
		return route.size();
	}

	public synchronized String addNode(double x, double y, double z) {
		return insertNode(route.size() + 1, x, y, z);
	}

	public synchronized String insertNode(int index1Based, double x, double y, double z) {
		if (active) {
			return "stop Route Walker before editing route";
		}
		RouteNode node = new RouteNode(x, y, z);
		String reason = RouteStore.canInsert(route, index1Based, node);
		if (reason != null) {
			return reason;
		}
		// Existing nodes and their legacy metadata are retained; coordinates alone
		// determine the route being edited.
		List<RouteNode> edited = new ArrayList<>(route);
		edited.add(index1Based - 1, node);
		String saveWorld = route.isEmpty() ? currentWorldOrSaved() : savedWorldForEdit();
		String saveDimension = route.isEmpty() ? currentDimensionOrSaved() : savedDimensionForEdit();
		if (!RouteStore.replaceAfterSave(route, edited,
				() -> RouteFile.saveAtomic(edited, saveWorld, saveDimension))) {
			MacroLogger.get().log("MINING_ROUTE_SAVE_FAILED operation=insert nodes=" + edited.size());
			return "could not save route";
		}
		worldId = saveWorld;
		dimension = saveDimension;
		routeVersion++;
		return null;
	}

	public synchronized String removeNode(int index1Based) {
		if (active) {
			return "stop Route Walker before editing route";
		}
		if (index1Based < 1 || index1Based > route.size()) {
			return "index out of range (1-" + route.size() + ")";
		}
		List<RouteNode> edited = new ArrayList<>(route);
		edited.remove(index1Based - 1);
		List<String> validationErrors = RouteStore.validateLoaded(edited);
		if (!validationErrors.isEmpty()) {
			return validationErrors.get(0);
		}
		if (!RouteStore.replaceAfterSave(route, edited,
				() -> RouteFile.saveAtomic(edited, savedWorldForEdit(), savedDimensionForEdit()))) {
			MacroLogger.get().log("MINING_ROUTE_SAVE_FAILED operation=remove nodes=" + edited.size());
			return "could not save route";
		}
		routeVersion++;
		return null;
	}

	public synchronized String clearRouteChecked() {
		if (active) {
			return "stop Route Walker before editing route";
		}
		String saveWorld = currentWorldOrSaved();
		String saveDimension = currentDimensionOrSaved();
		if (!RouteFile.saveAtomic(List.of(), saveWorld, saveDimension)) {
			MacroLogger.get().log("MINING_ROUTE_SAVE_FAILED operation=clear nodes=0");
			return "could not save route";
		}
		route.clear();
		worldId = saveWorld;
		dimension = saveDimension;
		routeVersion++;
		return null;
	}

	private String currentWorldOrSaved() {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.level != null) {
			String current = worldId(mc);
			if (!current.isEmpty()) {
				return current;
			}
		}
		return savedWorldForEdit();
	}

	private String currentDimensionOrSaved() {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.level != null) {
			String current = dimension(mc);
			if (!current.isEmpty()) {
				return current;
			}
		}
		return savedDimensionForEdit();
	}

	private String savedWorldForEdit() {
		return worldId == null ? "" : worldId;
	}

	private String savedDimensionForEdit() {
		return dimension == null ? "" : dimension;
	}

	// ==== 開始・停止 ====

	public boolean isActive() {
		return active;
	}

	public boolean isJoining() {
		return active && joining;
	}

	public int currentTarget1Based() {
		return follower.getTargetIndex() + 1;
	}

	public int laps() {
		return follower.getLaps();
	}

	public String getStopReason() {
		return stopReason;
	}

	/**
	 * hotbar操作の直後に呼ばれる。持ち替え・ツール消失・停止条件の即時検証と、
	 * 直近の採掘入力の再適用だけを行う。経路・角度・角速度・タイマーは進めないため、
	 * 同一tickにtickEndと両方呼ばれても1tick分を二度足さない。
	 */
	public void refreshAfterHotbar(Minecraft mc) {
		if (!active) {
			return;
		}
		String stop = validateSession(mc);
		if (stop != null) {
			stop(mc, stop);
			return;
		}
		session.update(sessionInput, lastWant, null, mc.isWindowActive());
	}

	public void toggle(Minecraft mc) {
		if (active) {
			stop(mc, "MANUAL_STOP");
		} else {
			start(mc);
		}
	}

	public void start(Minecraft mc) {
		if (active) {
			return;
		}
		if (mc == null || mc.player == null || mc.level == null) {
			notify(mc, "[DragSim] Route Walker cannot start — no active world");
			return;
		}
		if (mc.screen != null) {
			notify(mc, "[DragSim] Route Walker cannot start — GUI is open");
			return;
		}
		AutomationCoordinator.Owner currentOwner = AutomationCoordinator.owner();
		if (currentOwner != AutomationCoordinator.Owner.NONE
				&& currentOwner != AutomationCoordinator.Owner.ROUTE_WALKER) {
			notify(mc, "[DragSim] Cannot start Route Walker — "
					+ currentOwner.displayName() + " is active");
			MacroLogger.get().log("MINING_START_REJECTED reason=" + currentOwner);
			return;
		}
		List<RouteNode> snapshot = routeSnapshot();
		if (snapshot.size() < 2) {
			notify(mc, "[DragSim] Route Walker cannot start — need at least 2 route nodes");
			return;
		}
		int slot = mc.player.getInventory().getSelectedSlot();
		ItemStack held = mc.player.getMainHandItem();
		RouteWalkerToolPolicy.ToolState tool = RouteWalkerToolPolicy.snapshot(slot, held);
		if (!RouteWalkerToolPolicy.canStart(tool)) {
			String why = tool.empty() ? "empty hand" : "unsuitable tool for End Stone";
			notify(mc, "[DragSim] Route Walker cannot start — " + why);
			MacroLogger.get().log("MINING_START_REJECTED reason=TOOL hold=" + RouteWalkerToolPolicy.describe(tool));
			return;
		}
		double px = mc.player.getX();
		double py = mc.player.getY();
		double pz = mc.player.getZ();
		follower.setRoute(snapshot);
		int join = follower.selectJoinIndex(px, py, pz);
		if (join < 0) {
			notify(mc, "[DragSim] Route Walker cannot start — too far from route");
			MacroLogger.get().log("MINING_START_REJECTED reason=TOO_FAR");
			return;
		}
		String nowWorld = worldId(mc);
		String nowDim = dimension(mc);
		if (!AutomationCoordinator.tryAcquire(AutomationCoordinator.Owner.ROUTE_WALKER)) {
			notify(mc, "[DragSim] Route Walker cannot start — another automation is active");
			return;
		}
		synchronized (this) {
			if (active) {
				return;
			}
			follower.join(join, px, py, pz);
			activeRoute = snapshot;
			startTool = tool;
			sessionPlayer = mc.player;
			sessionLevel = mc.level;
			worldId = nowWorld;
			dimension = nowDim;
			regenWaitTicks = 0;
			joining = true;
			active = true;
			stopReason = "-";
			aligned = false;
			lastWant = RouteWalkerInputSession.Want.none();
		}
		// 開始時のスナップはしない。旋回制限を通して滑らかに真下・次ノード方向へ向く。
		rotation.syncTo(mc.player.getYRot());
		lastAppliedYaw = mc.player.getYRot();
		lastAppliedPitch = mc.player.getXRot();
		// 開始時点のsnapshotを公開し、古い旋回の再生を防ぐ。
		if (settings.isWASDMovement()) {
			// Camera yaw must remain the player's own yaw in WASD mode.
			MiningCameraSmoothing.invalidate(MiningCameraSmoothing.Owner.ROUTE_WALKER);
		} else {
			MiningCameraSmoothing.publishRoute(rotation.previousContinuous(), rotation.currentContinuous());
		}
		MacroLogger.get().log(String.format(Locale.ROOT,
				"MINING_START nodes=%d join=%d tool=%s", snapshot.size(), join + 1,
				RouteWalkerToolPolicy.describe(tool)));
		notify(mc, "[DragSim] Route Walker ON — " + snapshot.size() + " nodes");
	}

	public void stop(Minecraft mc, String reason) {
		String resolvedReason = reason == null ? "STOPPED" : reason;
		synchronized (this) {
			if (!active) {
				return;
			}
			active = false;
			joining = false;
			activeRoute = List.of();
			stopReason = resolvedReason;
			regenWaitTicks = 0;
			aligned = false;
			lastWant = RouteWalkerInputSession.Want.none();
			sessionPlayer = null;
			sessionLevel = null;
		}
		rotation.reset();
		// 停止・再開時に古い旋回を再生しないようsnapshotを捨てる。
		MiningCameraSmoothing.invalidate(MiningCameraSmoothing.Owner.ROUTE_WALKER);
		AutomationCoordinator.release(AutomationCoordinator.Owner.ROUTE_WALKER);
		// 手動停止は旋回を慣性で止める(StopInertia)。
		if ("MANUAL_STOP".equals(resolvedReason)) {
			StopInertia.onManualStop(mc);
		}
		// 所有入力だけを解除する。フォーカス復帰後の物理押下は壊さない。
		boolean focused = mc != null && mc.isWindowActive();
		session.update(sessionInput, RouteWalkerInputSession.Want.none(), resolvedReason, focused);
		MacroLogger.get().log("MINING_STOP reason=" + resolvedReason + " laps=" + follower.getLaps());
		String display = StopReasons.display(resolvedReason);
		AlertMonitor.onMacroStopped(mc, "Route Walker", resolvedReason, display);
		if (!"SILENT".equals(reason)) {
			notify(mc, "[DragSim] Route Walker OFF — " + display);
		}
	}

	// ==== tick ====

	/**
	 * 即時停止条件の検証。経路・角度・タイマーを進めないため、
	 * tickEndとrefreshAfterHotbarの両方から安全に呼べる。
	 * @return 停止理由。継続可能ならnull。
	 */
	private String validateSession(Minecraft mc) {
		if (mc == null || mc.player == null || mc.level == null) {
			return "WORLD_LOST";
		}
		if (AutomationCoordinator.owner() != AutomationCoordinator.Owner.ROUTE_WALKER) {
			return "OWNERSHIP_LOST";
		}
		if (mc.player.isDeadOrDying() || !mc.player.isAlive()) {
			return "PLAYER_DIED";
		}
		if (sessionPlayer != null && mc.player != sessionPlayer) {
			return "WORLD_LOST";
		}
		if (sessionLevel != null && mc.level != sessionLevel) {
			return "WORLD_LOST";
		}
		if (mc.screen != null) {
			return "GUI_OPENED";
		}
		// 持ち替え検知(スロット・識別子・適性)。
		int slot = mc.player.getInventory().getSelectedSlot();
		ItemStack held = mc.player.getMainHandItem();
		RouteWalkerToolPolicy.ToolState current = RouteWalkerToolPolicy.snapshot(slot, held);
		if (RouteWalkerToolPolicy.shouldStop(startTool, current)) {
			return current.empty() ? "EMPTY_HAND"
					: !current.suitable() ? "TOOL_UNSUITABLE" : "TOOL_CHANGED";
		}
		return null;
	}

	/**
	 * END_CLIENT_TICKから1tickにつき1回だけ呼ぶ。経路・旋回・タイマーを進める
	 * 唯一の経路。render callbackは旋回を所有せず、確定snapshotを読むだけ。
	 */
	public void tickEnd(Minecraft mc) {
		if (!active) {
			return;
		}
		String stop = validateSession(mc);
		if (stop != null) {
			stop(mc, stop);
			return;
		}

		double px = mc.player.getX();
		double py = mc.player.getY();
		double pz = mc.player.getZ();
		RouteFollower.AdvanceStop adv = follower.tick(px, py, pz, settings.isDeviationCheck());
		if (adv == RouteFollower.AdvanceStop.TELEPORT) {
			stop(mc, "TELEPORTED");
			return;
		}
		if (adv == RouteFollower.AdvanceStop.DEVIATED) {
			stop(mc, "DEVIATED");
			return;
		}
		if (joining && follower.isJoined()) {
			joining = false;
			MacroLogger.get().log("MINING_JOINED target=" + currentTarget1Based());
		}

		double targetYaw = follower.desiredYaw(px, pz);
		boolean wasdMovement = settings.isWASDMovement();
		// Auto Turn keeps the established linear yaw controller. WASD Only leaves
		// horizontal camera yaw entirely under the player's control.
		double appliedYaw = wasdMovement ? mc.player.getYRot()
				: rotation.update(targetYaw, settings.getTurnSpeedDps());
		// 前進判定は制限後の実際のyawで行う(15°で再開・20°で停止のヒステリシス)。
		double err = MiningRotationController.angleError(targetYaw, appliedYaw);
		if (aligned) {
			if (Math.abs(err) > YAW_PAUSE_DEG) {
				aligned = false;
			}
		} else if (Math.abs(err) <= YAW_RESUME_DEG) {
			aligned = true;
		}

		// 安全確認: 前方・足元・落下・未ロード。
		// In WASD mode safety follows the quantized direction actually emitted to
		// the standard key mappings, while Auto Turn follows its applied yaw.
		MovementInput plannedMovement = wasdMovement
				? wasdInputForTarget(targetYaw, mc.player.getYRot()) : MovementInput.none();
		double movementYaw = wasdMovement
				? movementYawForInput(plannedMovement, mc.player.getYRot()) : appliedYaw;
		RouteSafety.Safety safety = RouteSafety.evaluateSafety(mc, activeRoute, movementYaw);
		switch (safety) {
			case WALL -> {
				stop(mc, "WALL_BLOCKED");
				return;
			}
			case UNLOADED -> {
				stop(mc, "CHUNK_UNLOADED");
				return;
			}
			case FELL -> {
				stop(mc, "FELL");
				return;
			}
			case ERROR -> {
				stop(mc, "SAFETY_CHECK_FAILED");
				return;
			}
			case FLOOR_MISSING -> {
				regenWaitTicks++;
				if (wasdMovement) {
					applyPitchOnly(mc, 90.0);
				} else {
					applyRotationAndPublish(mc, appliedYaw, 90.0);
				}
				// 待機中は前進・Attackを残さない。
				lastWant = RouteWalkerInputSession.Want.none();
				session.update(sessionInput, lastWant, null, mc.isWindowActive());
				follower.clearStuckBaseline();
				if (regenWaitTicks >= REGEN_WAIT_MAX_TICKS) {
					stop(mc, "FLOOR_MISSING_TIMEOUT");
				}
				return;
			}
			case OK -> {
			}
		}
		regenWaitTicks = 0;

		// 合流完了後は、次ノードへ旋回している間も巡回を継続する。
		// 角度だけで入力を止めると90度/折返しで不自然に停止し、実際の
		// 進行方向に対する安全判定・逸脱判定と矛盾するため、停止条件は
		// RouteSafety/deviated/stuck側に集約する。初期合流中だけ停止。
		// WASD can approach the initial node without waiting for yaw alignment.
		boolean wantMovement = wasdMovement || shouldHoldForward(follower.isJoined(), aligned);
		boolean wantSprint = shouldHoldSprint(follower.isJoined(), joining);
		// 合流中は採掘を開始しない。
		boolean wantAttack = !joining && RouteSafety.isEndStoneBelow(mc);

		if (wasdMovement) {
			applyPitchOnly(mc, 90.0);
			lastWant = new RouteWalkerInputSession.Want(wantAttack, plannedMovement.forward(),
					plannedMovement.backward(), plannedMovement.left(), plannedMovement.right(),
					wantSprint && plannedMovement.forward());
		} else {
			applyRotationAndPublish(mc, appliedYaw, 90.0);
			lastWant = new RouteWalkerInputSession.Want(wantAttack, wantMovement, wantSprint);
		}
		session.update(sessionInput, lastWant, null, mc.isWindowActive());

		if (wantMovement) {
			boolean stuck = follower.updateStuck(px, pz, true);
			if (stuck) {
				stop(mc, "STUCK");
			}
		} else {
			follower.clearStuckBaseline();
		}
	}

	/** Movement policy shared by the live controller and route regression tests. */
	static boolean shouldHoldForward(boolean routeJoined, boolean initiallyAligned) {
		return routeJoined || initiallyAligned;
	}

	static boolean shouldHoldSprint(boolean routeJoined, boolean joining) {
		return routeJoined && !joining;
	}

	/** Standard digital WASD directions for a route vector in world X/Z. */
	record MovementInput(boolean forward, boolean backward, boolean left, boolean right) {
		static MovementInput none() {
			return new MovementInput(false, false, false, false);
		}
	}

	/**
	 * Maps a target yaw to the player's current local WASD axes. The yaw is
	 * never changed by this helper; Minecraft normalizes diagonal key input.
	 */
	static MovementInput wasdInputForTarget(double targetYaw, double playerYaw) {
		int sector = (int) Math.round(RotationMath.wrapDegrees(targetYaw - playerYaw) / 45.0);
		sector = ((sector % 8) + 8) % 8;
		return switch (sector) {
			case 0 -> new MovementInput(true, false, false, false);
			case 1 -> new MovementInput(true, false, false, true);
			case 2 -> new MovementInput(false, false, false, true);
			case 3 -> new MovementInput(false, true, false, true);
			case 4 -> new MovementInput(false, true, false, false);
			case 5 -> new MovementInput(false, true, true, false);
			case 6 -> new MovementInput(false, false, true, false);
			default -> new MovementInput(true, false, true, false);
		};
	}

	static double movementYawForInput(MovementInput input, double playerYaw) {
		double forward = (input.forward() ? 1.0 : 0.0) - (input.backward() ? 1.0 : 0.0);
		double right = (input.right() ? 1.0 : 0.0) - (input.left() ? 1.0 : 0.0);
		if (forward == 0.0 && right == 0.0) {
			return playerYaw;
		}
		return playerYaw + Math.toDegrees(Math.atan2(right, forward));
	}

	/**
	 * 回転を適用する。yRotO/xRotOには前tickの適用値を書くことで、
	 * 26.2の通常のtick間補間を活かす(無条件の恒等化で補間を消さない)。
	 * tick確定の前値・現在値(連続角)をカメラ補間用のsnapshotとして公開する。
	 * render側からplayer yawを積分し直す処理はない。
	 */
	private void applyRotation(Minecraft mc, double yaw, double pitch) {
		try {
			mc.player.setYRot((float) yaw);
			mc.player.setXRot((float) pitch);
			mc.player.yRotO = (float) lastAppliedYaw;
			mc.player.xRotO = (float) lastAppliedPitch;
			lastAppliedYaw = yaw;
			lastAppliedPitch = pitch;
		} catch (Exception ignored) {
		}
	}

	private void applyRotationAndPublish(Minecraft mc, double yaw, double pitch) {
		applyRotation(mc, yaw, pitch);
		MiningCameraSmoothing.publishRoute(rotation.previousContinuous(), rotation.currentContinuous());
	}

	/** WASD mode owns the downward pitch but deliberately leaves player yaw alone. */
	private void applyPitchOnly(Minecraft mc, double pitch) {
		MiningCameraSmoothing.invalidate(MiningCameraSmoothing.Owner.ROUTE_WALKER);
		try {
			lastAppliedYaw = mc.player.getYRot();
			rotation.syncTo(lastAppliedYaw);
			mc.player.setXRot((float) pitch);
			mc.player.xRotO = (float) lastAppliedPitch;
			lastAppliedPitch = pitch;
		} catch (Exception ignored) {
		}
	}

	// ==== world identity & input helpers ====

	private static String worldId(Minecraft mc) {
		try {
			if (mc.getCurrentServer() != null && mc.getCurrentServer().ip != null) {
				return "server:" + mc.getCurrentServer().ip;
			}
			IntegratedServer integrated = mc.getSingleplayerServer();
			if (integrated != null) {
				String name = integrated.getWorldData().getLevelName();
				if (name != null && !name.isEmpty()) {
					return "local:" + name;
				}
			}
		} catch (Exception ignored) {
		}
		return "singleplayer";
	}

	private static String dimension(Minecraft mc) {
		try {
			return mc.level.dimension().identifier().toString();
		} catch (Exception e) {
			return "";
		}
	}

	private void notify(Minecraft mc, String message) {
		MacroNotifications.send(mc, message);
	}

	private static boolean physicalDown(Function<Minecraft, KeyMapping> key) {
		Minecraft mc = Minecraft.getInstance();
		return mc != null && mc.options != null && PhysicalInput.isDown(mc, key.apply(mc));
	}

	private static void setKeyDown(Function<Minecraft, KeyMapping> key, boolean down) {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.options != null) {
			KeyMapping mapping = key.apply(mc);
			if (mapping != null) {
				PhysicalInput.setKeyDown(mc, mapping, down);
			}
		}
	}
}
