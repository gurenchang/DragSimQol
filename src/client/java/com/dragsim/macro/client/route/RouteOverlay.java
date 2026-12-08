package com.dragsim.macro.client.route;

import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.gui.GuiPaint;
import com.dragsim.macro.client.gui.GuiTheme;
import com.dragsim.macro.client.gui.UiFont;
import com.dragsim.macro.client.render.ScreenProjection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * 採掘ルート描画(HUD overlay)。戦闘ESPのON/OFF・DEBUGモード・戦闘マクロ状態に依存しない。
 * マクロOFF中・1ノード・再起動直後の読込ルートも表示する。
 * ノードは保存座標に固定し、表示の高さで保存座標・到達判定を変更しない。
 * 描画は状態を読むだけで、採掘の進行を進めない(アニメ位相は描画時刻のみ参照)。
 *
 * 見た目は黒×紫・Oxaniumに合わせる。次のノードを主役(太いリング+明滅+Target表示)、
 * 接続線で順序を補助、番号ラベルを添える。色・径・文字の組合せで役割を伝える。
 */
public final class RouteOverlay implements HudElement {
	/** 表示距離(blocks)。 */
	public static final double VIEW_DISTANCE = 64.0;
	/** 1フレームの上限。 */
	public static final int MAX_MARKERS = 128;
	public static final int MAX_LABELS = 32;
	private static final int SAMPLES_PER_EDGE = 24;
	private static final double MARKER_Y = 0.05;
	private static final double LABEL_Y = 0.25;
	/** 目標リングの明滅周期(ms)。位置は揺らさない。 */
	private static final long TARGET_PULSE_PERIOD_MS = 1500;
	/** グロー・線幅ぶんを含めた描画境界の余白(px)。 */
	private static final double CLIP_MARGIN_PX = 24.0;

	// 採掘専用の派生色(GuiThemeトークン基準。一箇所にまとめる)。
	// Accent-derived colours are read per frame so a theme change applies at once.
	private static int colorNodeRing() { return GuiPaint.withAlpha(GuiTheme.ACCENT_DIM, 0xE0); }
	private static final int COLOR_NODE_CENTER = GuiPaint.withAlpha(0xF5EDFF, 0xFF);
	private static int colorLine() { return GuiPaint.withAlpha(GuiTheme.ACCENT_DIM, 0x80); }
	private static int colorTargetRing() { return GuiPaint.withAlpha(GuiTheme.ACCENT, 0xFF); }
	private static int colorTargetGlow() { return GuiPaint.withAlpha(GuiTheme.ACCENT, 0x50); }
	private static int colorTargetLine() { return GuiPaint.withAlpha(GuiTheme.ACCENT, 0xC0); }
	private static int colorChevron() { return GuiPaint.withAlpha(GuiTheme.ACCENT_BRIGHT, 0xFF); }
	private static final int COLOR_TEXT = GuiTheme.TEXT_PRIMARY;
	private static final int COLOR_LABEL_BG = 0xA0000000;

	private final RouteWalkerController routeWalker;

	// route変更時のみ作り直すsnapshot(フレーム毎のコピー・文字列生成・ファイルI/Oを避ける)。
	private long cachedVersion = -1;
	private int cachedScale;
	private List<RouteNode> cachedNodes = List.of();
	private List<Component> cachedLabels = List.of();
	private int cachedTargetIndex = -1;
	private Component cachedTargetLabel;

	// 毎フレーム使い回すバッファ(選択ソート用List・投影/clip scratch)。
	private final Matrix4f viewProjection = new Matrix4f();
	private final Vector4f clip = new Vector4f();
	private final double[] scratchA = new double[2];
	private final double[] scratchB = new double[2];
	private final double[] clipOut = new double[4];
	private final List<Integer> orderBuffer = new ArrayList<>();
	private boolean[] drawnBuffer = new boolean[0];
	private double livePlayerX, livePlayerZ;
	private int liveNodeCount;
	private final RouteFollowerPositions livePositions = new RouteFollowerPositions() {
		@Override
		public int size() {
			return liveNodeCount;
		}

		@Override
		public boolean inRange(int i) {
			return distanceSq(i) <= VIEW_DISTANCE * VIEW_DISTANCE;
		}

		@Override
		public double distanceSq(int i) {
			return cachedNodes.get(i).horizontalDistSq(livePlayerX, livePlayerZ);
		}
	};

	public RouteOverlay(RouteWalkerController routeWalker) {
		this.routeWalker = routeWalker;
	}

	/**
	 * 表示条件の画面判定(純粋)。ワールドあり・F1非表示・Show Route・world一致は別途確認し、
	 * screenはnullまたはChatScreen(派生含む)の場合に表示する。他GUIは従来どおり非表示。
	 */
	static boolean screenAllowsDraw(boolean hasScreen, boolean isChat) {
		return !hasScreen || isChat;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		if (!routeWalker.getSettings().isShowRoute()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) {
			return;
		}
		// F1等の標準HUD非表示を尊重する。チャット中も表示するが、他GUIでは描かない。
		// チャットを開いても採掘の実行可否は変わらない(表示のみ継続)。
		Screen screen = null;
		try {
			if (mc.options.hideGui) {
				return;
			}
			screen = mc.screen;
		} catch (Exception ignored) {
		}
		if (!screenAllowsDraw(screen != null, screen instanceof ChatScreen)) {
			return;
		}
		RouteWalkerController.RouteView view = routeWalker.routeView();
		if (view.nodes().isEmpty()) {
			return;
		}
		// Route nodes are saved coordinates. Legacy world/dimension metadata is
		// retained in the view but does not hide coordinates from the overlay.
		refreshCache(view);

		Camera camera = mc.gameRenderer.getMainCamera();
		if (camera == null || camera.position() == null) {
			return;
		}
		// 補間後の同じカメラ行列を使う(カメラだけ滑らかでノードだけ飛ぶ状態を作らない)。
		camera.getViewRotationProjectionMatrix(viewProjection);
		Vec3 camPos = camera.position();
		int guiW = mc.getWindow().getGuiScaledWidth();
		int guiH = mc.getWindow().getGuiScaledHeight();
		Font font = mc.font;
		Vec3 playerPos = mc.player.position();

		int n = cachedNodes.size();
		boolean[] drawn = selectDrawn(playerPos, n, view.targetIndex(), view.active());
		double pulse = pulsePhase();
		drawEdges(graphics, camPos, guiW, guiH, playerPos, n, drawn, view, pulse);
		drawMarkers(graphics, font, camPos, guiW, guiH, n, drawn, view, pulse);
	}

	private static double pulsePhase() {
		return Math.floorMod(MacroClock.nowMs(), TARGET_PULSE_PERIOD_MS)
				/ (double) TARGET_PULSE_PERIOD_MS;
	}

	private void refreshCache(RouteWalkerController.RouteView view) {
		int scale = GuiPaint.scale();
		if (view.version() == cachedVersion && scale == cachedScale) {
			return;
		}
		cachedVersion = view.version();
		cachedScale = scale;
		cachedNodes = view.nodes();
		cachedTargetIndex = -1;
		cachedTargetLabel = null;
		List<Component> labels = new ArrayList<>(cachedNodes.size());
		for (int i = 0; i < cachedNodes.size(); i++) {
			labels.add(UiFont.text(String.format(Locale.ROOT, "#%02d", i + 1)));
		}
		cachedLabels = List.copyOf(labels);
	}

	private Component targetLabelFor(int index) {
		if (cachedTargetLabel == null || cachedTargetIndex != index) {
			cachedTargetIndex = index;
			cachedTargetLabel = UiFont.text(String.format(Locale.ROOT, "Target #%02d", index + 1));
		}
		return cachedTargetLabel;
	}

	/**
	 * 描画対象の選択(純粋ロジック)。範囲内の目標と近いノードを優先し、番号は振り直さない。
	 * 上限内なら全件・順序どおり(割当なし)。
	 */
	static boolean[] selectDrawn(RouteFollowerPositions positions, int targetIndex,
			boolean active) {
		return selectDrawn(positions, targetIndex, active, new ArrayList<>());
	}

	static boolean[] selectDrawn(RouteFollowerPositions positions, int targetIndex,
			boolean active, List<Integer> buffer) {
		boolean[] drawn = new boolean[positions.size()];
		fillDrawn(positions, targetIndex, active, buffer, drawn);
		return drawn;
	}

	private static void fillDrawn(RouteFollowerPositions positions, int targetIndex,
			boolean active, List<Integer> buffer, boolean[] drawn) {
		int n = positions.size();
		Arrays.fill(drawn, 0, n, false);
		if (n <= MAX_MARKERS) {
			for (int i = 0; i < n; i++) {
				drawn[i] = positions.inRange(i);
			}
			return;
		}
		// 上限超過時: 目標→近い順に詰める(再利用バッファをその場ソート)。
		buffer.clear();
		for (int i = 0; i < n; i++) {
			if (positions.inRange(i)) {
				buffer.add(i);
			}
		}
		buffer.sort((a, b) -> {
			boolean ta = active && a == targetIndex;
			boolean tb = active && b == targetIndex;
			if (ta != tb) {
				return ta ? -1 : 1;
			}
			return Double.compare(positions.distanceSq(a), positions.distanceSq(b));
		});
		for (int i = 0; i < Math.min(MAX_MARKERS, buffer.size()); i++) {
			drawn[buffer.get(i)] = true;
		}
	}

	private boolean[] selectDrawn(Vec3 playerPos, int n, int targetIndex, boolean active) {
		if (drawnBuffer.length < n) {
			drawnBuffer = new boolean[n];
		}
		livePlayerX = playerPos.x;
		livePlayerZ = playerPos.z;
		liveNodeCount = n;
		fillDrawn(livePositions, targetIndex, active, orderBuffer, drawnBuffer);
		return drawnBuffer;
	}

	/** テスト用の位置source abstraction。 */
	interface RouteFollowerPositions {
		int size();

		boolean inRange(int i);

		double distanceSq(int i);
	}

	/**
	 * 描画する辺の列挙(純粋ロジック)。登録順の隣接＋最後→先頭の閉路。
	 * 2ノードは同じ線の重複描画を避けて1辺だけにする。
	 */
	static List<int[]> edgeList(int nodeCount) {
		if (nodeCount < 2) {
			return List.of();
		}
		if (nodeCount == 2) {
			return List.of(new int[] {0, 1});
		}
		List<int[]> edges = new ArrayList<>(nodeCount);
		for (int i = 0; i < nodeCount; i++) {
			edges.add(new int[] {i, (i + 1) % nodeCount});
		}
		return edges;
	}

	/**
	 * Liang–Barskyによる画面矩形clip(純粋)。可視部分がなければnull、
	 * あればclip後の{x1,y1,x2,y2}を返す。ゼロ長は点として扱う。
	 */
	static double[] clipLineToRect(double x1, double y1, double x2, double y2,
			double minX, double minY, double maxX, double maxY) {
		double[] out = new double[4];
		return clipLineToRect(x1, y1, x2, y2, minX, minY, maxX, maxY, out) ? out : null;
	}

	/**
	 * Allocation-free Liang–Barsky clip into {@code out[0..3]} ({x1, y1, x2, y2}).
	 * Returns {@code false} if the segment lies completely outside the rectangle.
	 */
	static boolean clipLineToRect(double x1, double y1, double x2, double y2,
			double minX, double minY, double maxX, double maxY, double[] out) {
		double dx = x2 - x1;
		double dy = y2 - y1;
		if (Math.abs(dx) < 1e-9 && Math.abs(dy) < 1e-9) {
			if (x1 >= minX && x1 <= maxX && y1 >= minY && y1 <= maxY) {
				out[0] = x1;
				out[1] = y1;
				out[2] = x2;
				out[3] = y2;
				return true;
			}
			return false;
		}
		double t0 = 0.0;
		double t1 = 1.0;
		if (Math.abs(dx) < 1e-12) {
			if (x1 < minX || x1 > maxX) {
				return false;
			}
		} else {
			double tx0 = (minX - x1) / dx;
			double tx1 = (maxX - x1) / dx;
			if (dx < 0) {
				double tmp = tx0;
				tx0 = tx1;
				tx1 = tmp;
			}
			if (tx0 > t0) {
				t0 = tx0;
			}
			if (tx1 < t1) {
				t1 = tx1;
			}
			if (t0 > t1) {
				return false;
			}
		}
		if (Math.abs(dy) < 1e-12) {
			if (y1 < minY || y1 > maxY) {
				return false;
			}
		} else {
			double ty0 = (minY - y1) / dy;
			double ty1 = (maxY - y1) / dy;
			if (dy < 0) {
				double tmp = ty0;
				ty0 = ty1;
				ty1 = tmp;
			}
			if (ty0 > t0) {
				t0 = ty0;
			}
			if (ty1 < t1) {
				t1 = ty1;
			}
			if (t0 > t1) {
				return false;
			}
		}
		out[0] = x1 + dx * t0;
		out[1] = y1 + dy * t0;
		out[2] = x1 + dx * t1;
		out[3] = y1 + dy * t1;
		return true;
	}

	/** 現在の走行区間の入口ノード。入っていく区間だけを特定する。 */
	static int activeEdgeStart(int nodeCount, int targetIndex) {
		if (nodeCount < 2 || targetIndex < 0 || targetIndex >= nodeCount) {
			return -1;
		}
		return (targetIndex + nodeCount - 1) % nodeCount;
	}

	/**
	 * Whether edge (a, b) is the active walking leg. For a 2-node route, edge (0, 1)
	 * is shared by both legs, so return travel (1 -> 0) also activates it.
	 */
	static boolean isActiveEdge(int nodeCount, int a, int b, int activeStart, int targetIndex) {
		if (activeStart < 0 || targetIndex < 0) {
			return false;
		}
		if (a == activeStart && b == targetIndex) {
			return true;
		}
		return nodeCount == 2 && a == targetIndex && b == activeStart;
	}

	record EdgeSegment(int from, int to, boolean active) {
	}

	/** Pure helper exposing edge highlight and travel-oriented endpoints for tests. */
	static EdgeSegment resolveEdge(int nodeCount, int a, int b, int activeStart, int targetIndex) {
		boolean active = isActiveEdge(nodeCount, a, b, activeStart, targetIndex);
		return new EdgeSegment(active ? activeStart : a, active ? targetIndex : b, active);
	}

	private void drawEdges(GuiGraphicsExtractor graphics, Vec3 camPos, int guiW, int guiH,
			Vec3 playerPos, int n, boolean[] drawn, RouteWalkerController.RouteView view,
			double pulse) {
		double minX = -CLIP_MARGIN_PX;
		double minY = -CLIP_MARGIN_PX;
		double maxX = guiW + CLIP_MARGIN_PX;
		double maxY = guiH + CLIP_MARGIN_PX;
		int activeStart = view.active() && !view.joining()
				? activeEdgeStart(n, view.targetIndex()) : -1;
		int edgeCount = n < 2 ? 0 : (n == 2 ? 1 : n);
		for (int i = 0; i < edgeCount; i++) {
			int a = i;
			int b = (i + 1) % n;
			// 間引いた点同士を新しい接続線で結ばない。元の隣接関係だけで描く。
			if (!drawn[a] || !drawn[b]) {
				continue;
			}
			boolean isActiveEdge = isActiveEdge(n, a, b, activeStart, view.targetIndex());
			// When active (including 2-node return leg 1 -> 0), orient from -> to along travel direction.
			int from = isActiveEdge ? activeStart : a;
			int to = isActiveEdge ? view.targetIndex() : b;
			RouteNode na = cachedNodes.get(from);
			RouteNode nb = cachedNodes.get(to);
			drawEdge(graphics, camPos, guiW, guiH, minX, minY, maxX, maxY,
					na.x(), na.y() + MARKER_Y, na.z(),
					nb.x(), nb.y() + MARKER_Y, nb.z(),
					isActiveEdge ? colorTargetLine() : colorLine(),
					isActiveEdge ? pulse : -1.0);
		}
		// 合流中は現在位置→合流ノードを別扱いで描く(経路上の無関係な辺は強調しない)。
		if (view.active() && view.joining() && view.targetIndex() >= 0
				&& view.targetIndex() < n && drawn[view.targetIndex()]) {
			RouteNode t = cachedNodes.get(view.targetIndex());
			drawEdge(graphics, camPos, guiW, guiH, minX, minY, maxX, maxY,
					playerPos.x, playerPos.y + MARKER_Y, playerPos.z,
					t.x(), t.y() + MARKER_Y, t.z(),
					colorTargetLine(), pulse);
		}
	}

	private void drawEdge(GuiGraphicsExtractor graphics, Vec3 camPos, int guiW, int guiH,
			double minX, double minY, double maxX, double maxY,
			double x1, double y1, double z1, double x2, double y2, double z2,
			int color, double chevronPhase) {
		boolean pa = ScreenProjection.projectInto(
				viewProjection, clip, x1, y1, z1, camPos, guiW, guiH, scratchA);
		boolean pb = ScreenProjection.projectInto(
				viewProjection, clip, x2, y2, z2, camPos, guiW, guiH, scratchB);
		if (pa && pb) {
			double ax = scratchA[0];
			double ay = scratchA[1];
			double bx = scratchB[0];
			double by = scratchB[1];
			if (!clipLineToRect(ax, ay, bx, by, minX, minY, maxX, maxY, clipOut)) {
				return;
			}
			GuiPaint.line(graphics, clipOut[0], clipOut[1], clipOut[2], clipOut[3], 1f, color);
			if (chevronPhase >= 0) {
				drawChevrons(graphics, ax, ay, bx, by, minX, minY, maxX, maxY, chevronPhase);
			}
			return;
		}
		// 片方・両方が投影不可(カメラ後方等)の線分は分割サンプリングで可視部分だけ描く。
		drawSampledFallback(graphics, camPos, guiW, guiH, minX, minY, maxX, maxY,
				x1, y1, z1, x2, y2, z2, color);
	}

	/** 現在区間に進行方向へのシェブロンを流す(停止中は呼ばない)。 */
	private void drawChevrons(GuiGraphicsExtractor graphics, double ax, double ay,
			double bx, double by, double minX, double minY, double maxX, double maxY,
			double phase) {
		double dx = bx - ax;
		double dy = by - ay;
		double len = Math.hypot(dx, dy);
		if (len < 12.0) {
			return;
		}
		double ux = dx / len;
		double uy = dy / len;
		double nx = -uy;
		double ny = ux;
		int chevronColor = colorChevron();
		for (int k = 0; k < 2; k++) {
			double t = (phase + k * 0.5) % 1.0;
			// 端のマーカーと重ならないよう中央寄りに配置する。
			double tt = 0.25 + 0.5 * t;
			double px = ax + dx * tt;
			double py = ay + dy * tt;
			if (px < minX || px > maxX || py < minY || py > maxY) {
				continue;
			}
			int x0 = (int) Math.round(px);
			int y0 = (int) Math.round(py);
			int xb = (int) Math.round(px - ux * 3);
			int yb = (int) Math.round(py - uy * 3);
			int wing1X = (int) Math.round(xb + nx * 2);
			int wing1Y = (int) Math.round(yb + ny * 2);
			int wing2X = (int) Math.round(xb - nx * 2);
			int wing2Y = (int) Math.round(yb - ny * 2);
			graphics.fill(x0, y0, x0 + 1, y0 + 1, chevronColor);
			graphics.fill(wing1X, wing1Y, wing1X + 1, wing1Y + 1, chevronColor);
			graphics.fill(wing2X, wing2Y, wing2X + 1, wing2Y + 1, chevronColor);
		}
	}

	/** 投影不可端を含む線分の可視部分だけを分割サンプリングで描く。 */
	private void drawSampledFallback(GuiGraphicsExtractor graphics, Vec3 camPos, int guiW, int guiH,
			double minX, double minY, double maxX, double maxY,
			double x1, double y1, double z1, double x2, double y2, double z2, int color) {
		boolean havePrev = ScreenProjection.projectInto(
				viewProjection, clip, x1, y1, z1, camPos, guiW, guiH, scratchA);
		double ax = scratchA[0];
		double ay = scratchA[1];
		for (int i = 1; i <= SAMPLES_PER_EDGE; i++) {
			double t = i / (double) SAMPLES_PER_EDGE;
			double wx = x1 + (x2 - x1) * t;
			double wy = y1 + (y2 - y1) * t;
			double wz = z1 + (z2 - z1) * t;
			boolean cur = ScreenProjection.projectInto(
					viewProjection, clip, wx, wy, wz, camPos, guiW, guiH, scratchB);
			double bx = scratchB[0];
			double by = scratchB[1];
			if (havePrev && cur && clipLineToRect(ax, ay, bx, by, minX, minY, maxX, maxY, clipOut)) {
				GuiPaint.line(graphics, clipOut[0], clipOut[1], clipOut[2], clipOut[3], 1f, color);
			}
			havePrev = cur;
			ax = bx;
			ay = by;
		}
	}

	private void drawMarkers(GuiGraphicsExtractor graphics, Font font, Vec3 camPos,
			int guiW, int guiH, int n, boolean[] drawn, RouteWalkerController.RouteView view,
			double pulse) {
		int labels = 0;
		// 目標を先に描き、残りは登録順。ラベル上限超過分はマーカーのみ。
		for (int pass = 0; pass < 2; pass++) {
			for (int i = 0; i < n; i++) {
				boolean isTarget = view.active() && i == view.targetIndex();
				if ((pass == 0) != isTarget) {
					continue;
				}
				if (!drawn[i]) {
					continue;
				}
				RouteNode node = cachedNodes.get(i);
				if (!ScreenProjection.projectInto(viewProjection, clip,
						node.x(), node.y() + MARKER_Y, node.z(), camPos, guiW, guiH, scratchA)) {
					continue;
				}
				if (isTarget) {
					drawTargetMarker(graphics, scratchA[0], scratchA[1], pulse);
				} else {
					drawNodeMarker(graphics, scratchA[0], scratchA[1]);
				}
				if (labels >= MAX_LABELS) {
					continue;
				}
				if (!ScreenProjection.projectInto(viewProjection, clip,
						node.x(), node.y() + LABEL_Y, node.z(), camPos, guiW, guiH, scratchB)) {
					continue;
				}
				int sx = (int) Math.round(scratchB[0]);
				int sy = (int) Math.round(scratchB[1]) - 12;
				if (sx < -60 || sy < -24 || sx > guiW + 60 || sy > guiH + 24) {
					continue;
				}
				Component text = isTarget ? targetLabelFor(i) : cachedLabels.get(i);
				int half = font.width(text) / 2;
				graphics.fill(sx - half - 3, sy - 2, sx + half + 3, sy + font.lineHeight + 1,
						COLOR_LABEL_BG);
				graphics.centeredText(font, text, sx, sy,
						isTarget ? colorTargetRing() : COLOR_TEXT);
				labels++;
			}
		}
	}

	/** 通常ノード: 外径12pxの細い紫リングと白寄りの中心点。 */
	private void drawNodeMarker(GuiGraphicsExtractor graphics, double cx, double cy) {
		GuiPaint.ring(graphics, cx, cy, 6.0f, 1f, colorNodeRing());
		int x = (int) Math.round(cx);
		int y = (int) Math.round(cy);
		graphics.fill(x, y, x + 1, y + 1, COLOR_NODE_CENTER);
	}

	/** 目標ノード: 外径18px＋薄い外周リング。alphaだけ明滅し位置は揺らさない。 */
	private void drawTargetMarker(GuiGraphicsExtractor graphics, double cx, double cy,
			double pulse) {
		double glow = 0.6 + 0.4 * Math.sin(pulse * 2.0 * Math.PI);
		int ring = GuiPaint.withAlpha(GuiTheme.ACCENT, (int) Math.round(200 + 55 * glow));
		GuiPaint.ring(graphics, cx, cy, 13.0f, 1f, colorTargetGlow());
		GuiPaint.ring(graphics, cx, cy, 9.0f, 1f, ring);
		int x = (int) Math.round(cx);
		int y = (int) Math.round(cy);
		graphics.fill(x - 1, y, x + 2, y + 1, COLOR_NODE_CENTER);
		graphics.fill(x, y - 1, x + 1, y + 2, COLOR_NODE_CENTER);
	}
}
