package com.dragsim.macro.client.gui;

import com.dragsim.macro.DragsimMacroMod;
import com.dragsim.macro.client.combat.ZealotController;
import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.gui.GuiWidgets.DropdownSetting;
import com.dragsim.macro.client.gui.GuiWidgets.KeyboardAction;
import com.dragsim.macro.client.gui.GuiWidgets.Setting;
import com.dragsim.macro.client.gui.GuiWidgets.ToggleSetting;
import com.dragsim.macro.client.mining.MiningBotController;
import com.dragsim.macro.client.route.RouteWalkerController;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Five-page, mining-first operational control panel. */
public class DragsimMacroScreen extends Screen {
	private static final int HEADER_BUTTON = 22;
	private static final int SCROLL_STEP = 24;

	private final RouteWalkerController routeWalkerController;
	private final GuiPageContext pageContext;
	private final MacroPages macroPages;
	private final SettingsPages settingsPages;
	private final String modVersion;

	private GuiPage selectedPage = GuiPage.MINING_BOT;
	private int keyboardActionIndex = -1;
	private GuiLayout.Metrics layout;
	private boolean scrollbarDragging;
	private int scrollbarX, trackTop, trackBottom, barHeight, maxScroll;
	private final Map<GuiPage, Integer> scrollPerPage = new EnumMap<>(GuiPage.class);
	private final Map<GuiPage, List<Setting>> settingsPerPage = new EnumMap<>(GuiPage.class);
	private RouteEditorSetting routeEditor;

	/** Layout cache keyed by (page, contentW, contentRevision). */
	private int contentRevision;
	private GuiPage cachedLayoutPage;
	private int cachedLayoutWidth = -1;
	private int cachedLayoutRevision = -1;
	private GuiContent.Layout cachedLayout;

	/** Sidebar selection highlight: eased y (NaN = snap on the next frame). */
	private float navHighlightY = Float.NaN;
	private long lastFrameMs = -1;

	public DragsimMacroScreen(ZealotController zealotController,
			RouteWalkerController routeWalkerController, MiningBotController miningBotController) {
		super(Component.literal("DragSim Controls"));
		this.routeWalkerController = routeWalkerController;
		this.modVersion = resolveModVersion();
		this.pageContext = new GuiPageContext(
				zealotController, routeWalkerController, miningBotController,
				() -> minecraft,
				() -> { releaseCaptures(); minecraft.setScreen(null); },
				this::rebuildPages,
				() -> rebuildPages(selectedPage),
				this::routeEditor);
		this.macroPages = new MacroPages(pageContext);
		this.settingsPages = new SettingsPages(pageContext);
	}

	private static String resolveModVersion() {
		try {
			return FabricLoader.getInstance()
					.getModContainer(DragsimMacroMod.MOD_ID)
					.map(c -> "v" + c.getMetadata().getVersion().getFriendlyString())
					.orElse("");
		} catch (Exception ignored) {
			return "";
		}
	}

	private RouteEditorSetting routeEditor() {
		if (routeEditor == null) {
			routeEditor = new RouteEditorSetting(routeWalkerController, this::confirmClearRoute);
		}
		return routeEditor;
	}

	@Override protected void init() {
		if (layout != null) releaseCaptures();
		keyboardActionIndex = -1;
		scrollbarDragging = false;
		navHighlightY = Float.NaN;
		layout = GuiLayout.calculate(width, height);
		cachedLayout = null;
		clampCurrentScroll();
	}

	// ==================================================================== header geometry

	private int closeX() { return layout.windowX() + layout.windowW() - HEADER_BUTTON - 8; }
	private int headerButtonY() { return layout.windowY() + (GuiTheme.HEADER_HEIGHT - HEADER_BUTTON) / 2; }
	private boolean compactHeader() { return layout.contentW() < 250; }
	private int controlsW() { return compactHeader() ? HEADER_BUTTON : font.width(UiFont.text("Controls")) + 32; }
	private int controlsX() { return closeX() - 6 - controlsW(); }

	// ==================================================================== render

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		long now = MacroClock.nowMs();
		float dt = lastFrameMs < 0 ? 0f : Math.min(100f, now - lastFrameMs);
		lastFrameMs = now;
		GuiPaint.overlay(g, width, height);
		int wx = layout.windowX(), wy = layout.windowY(), ww = layout.windowW(), wh = layout.windowH();
		int sw = layout.sidebarW();
		GuiPaint.shadow(g, wx, wy, ww, wh, GuiTheme.CORNER_RADIUS, 14, 0xC0);
		// frosted window body over the blurred world
		GuiPaint.roundedRectOutlined(g, wx, wy, ww, wh, GuiTheme.CORNER_RADIUS, GuiTheme.WINDOW_GLASS,
				GuiPaint.lerpColor(GuiTheme.WINDOW_BORDER, GuiTheme.ACCENT_DIM, 0.35f));
		// sidebar column (rounded on the window's left corners only)
		GuiPaint.roundedRect(g, wx + 0.5f, wy + 0.5f, sw, wh - 1, GuiTheme.CORNER_RADIUS - 0.5f, GuiTheme.SIDEBAR);
		g.fill(wx + sw - GuiTheme.CORNER_RADIUS, wy + 1, wx + sw, wy + wh - 1, GuiTheme.SIDEBAR);
		GuiPaint.vhairline(g, wx + sw, wy + 1, wy + wh - 1, GuiTheme.BORDER);
		renderSidebar(g, mouseX, mouseY, dt);
		renderHeader(g, mouseX, mouseY);
		renderContent(g, mouseX, mouseY);
	}

	private void renderSidebar(GuiGraphicsExtractor g, int mouseX, int mouseY, float dt) {
		int wx = layout.windowX(), wy = layout.windowY(), wh = layout.windowH(), sw = layout.sidebarW();
		// brand: the End Crystal mark in the bright accent, then the name (no badge tile)
		int bx = wx + GuiTheme.PADDING, logo = 16;
		int by = wy + (GuiTheme.HEADER_HEIGHT - logo) / 2;
		GuiPaint.icon(g, GuiPaint.Icon.LOGO, bx, by, logo, GuiTheme.ACCENT_BRIGHT);
		int textX = bx + logo + 6;
		g.text(font, GuiWidgets.fitted(font, "DragSim", wx + sw - 8 - textX), textX,
				wy + (GuiTheme.HEADER_HEIGHT - UiFont.BODY_H) / 2, GuiTheme.TEXT_PRIMARY, false);
		// navigation
		GuiPage[] pages = GuiPage.values();
		int navX = wx + 6, navW = sw - GuiTheme.PADDING, rowH = layout.navRowH();
		g.text(font, UiFont.small(GuiPage.Group.MACROS.label()), wx + 14,
				GuiLayout.navItemY(layout, 0) - GuiLayout.GROUP_LABEL_H + 5,
				GuiTheme.TEXT_DISABLED, false);
		g.text(font, UiFont.small(GuiPage.Group.SETTINGS.label()), wx + 14,
				GuiLayout.navItemY(layout, GuiLayout.MACRO_PAGES) - GuiLayout.GROUP_LABEL_H + 5,
				GuiTheme.TEXT_DISABLED, false);
		int hoveredNav = GuiLayout.navIndexAt(layout, mouseX, mouseY, pages.length);
		int itemH = rowH - 2;
		// The selection highlight glides between items instead of jumping.
		float targetY = GuiLayout.navItemY(layout, selectedPage.ordinal());
		navHighlightY = Float.isNaN(navHighlightY) ? targetY
				: navHighlightY + (targetY - navHighlightY) * Math.min(1f, dt / GuiTheme.NAV_GLIDE_MS);
		if (Math.abs(targetY - navHighlightY) < 0.05f) navHighlightY = targetY;
		for (GuiPage page : pages) {
			int i = page.ordinal();
			int y = GuiLayout.navItemY(layout, i);
			if (page != selectedPage && i == hoveredNav)
				GuiPaint.roundedRect(g, navX, y, navW, itemH, GuiTheme.CONTROL_RADIUS, GuiTheme.SURFACE_HOVER);
		}
		float hy = navHighlightY;
		GuiPaint.roundedRect(g, navX, hy, navW, itemH, GuiTheme.CONTROL_RADIUS, GuiTheme.SIDEBAR_SELECTED);
		GuiPaint.horizontalFade(g, navX, Math.round(hy) + 2, navW / 2, itemH - 4, GuiPaint.withAlpha(GuiTheme.ACCENT, 0x18));
		GuiPaint.roundedRect(g, wx + 1, hy + 5, 3, itemH - 10, 1.5f, GuiTheme.ACCENT);
		for (GuiPage page : pages) {
			int i = page.ordinal();
			int y = GuiLayout.navItemY(layout, i);
			boolean selected = page == selectedPage;
			boolean hovered = i == hoveredNav;
			int iconColor = selected ? GuiTheme.ACCENT_BRIGHT : hovered ? GuiTheme.TEXT_PRIMARY : GuiTheme.TEXT_SECONDARY;
			GuiPaint.icon(g, page.icon(), navX + 8, y + (itemH - 10) / 2f, 10, iconColor);
			g.text(font, GuiWidgets.fitted(font, page.label(), navW - 30), navX + 24, y + (itemH - UiFont.BODY_H) / 2,
					selected || hovered ? GuiTheme.TEXT_PRIMARY : GuiTheme.TEXT_SECONDARY, false);
		}
		// footer
		int lastBottom = GuiLayout.navItemY(layout, pages.length - 1) + rowH;
		if (!modVersion.isEmpty() && wy + wh - 16 > lastBottom + 4)
			g.text(font, UiFont.small(modVersion), wx + 14, wy + wh - 14, GuiTheme.TEXT_DISABLED, false);
	}

	private void renderHeader(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		int wy = layout.windowY();
		int ty = wy + (GuiTheme.HEADER_HEIGHT - UiFont.BODY_H) / 2;
		// breadcrumb: GROUP / Page
		int x = layout.contentX() + 2;
		if (!compactHeader()) {
			Component group = UiFont.small(selectedPage.groupLabel());
			Component slash = UiFont.text("/");
			g.text(font, group, x, ty + 1, GuiTheme.TEXT_DISABLED, false);
			x += font.width(group) + 6;
			g.text(font, slash, x, ty, GuiTheme.TEXT_DISABLED, false);
			x += font.width(slash) + 6;
		}
		g.text(font, GuiWidgets.fitted(font, selectedPage.label(), controlsX() - x - 8), x, ty,
				GuiTheme.TEXT_PRIMARY, false);
		// Minecraft key binds
		int by = headerButtonY();
		int cx = controlsX(), cw = controlsW();
		boolean controlsHover = GuiLayout.inside(mouseX, mouseY, cx, by, cw, HEADER_BUTTON);
		if (compactHeader()) {
			GuiPaint.button(g, cx, by, cw, HEADER_BUTTON, GuiPaint.ButtonStyle.SECONDARY, controlsHover);
			GuiPaint.icon(g, GuiPaint.Icon.KEYBOARD, cx + 6, by + 6, 10,
					controlsHover ? GuiTheme.ACCENT_BRIGHT : GuiTheme.TEXT_SECONDARY);
			if (controlsHover) g.setTooltipForNextFrame(font, UiFont.text("Minecraft Controls"), mouseX, mouseY);
		} else {
			GuiPaint.button(g, font, cx, by, cw, HEADER_BUTTON, GuiPaint.Icon.KEYBOARD, "Controls",
					GuiPaint.ButtonStyle.SECONDARY, controlsHover);
		}
		// close
		boolean closeHover = GuiLayout.inside(mouseX, mouseY, closeX(), by, HEADER_BUTTON, HEADER_BUTTON);
		if (closeHover) GuiPaint.roundedRect(g, closeX(), by, HEADER_BUTTON, HEADER_BUTTON, GuiTheme.CONTROL_RADIUS,
				GuiTheme.DANGER_TINT);
		GuiPaint.icon(g, GuiPaint.Icon.CLOSE, closeX() + 6, by + 6, 10,
				closeHover ? GuiTheme.DANGER : GuiTheme.TEXT_SECONDARY);
		GuiPaint.hairline(g, layout.windowX() + layout.sidebarW() + 1, wy + GuiTheme.HEADER_HEIGHT,
				layout.windowX() + layout.windowW() - 1, GuiTheme.DIVIDER);
	}

	private void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		int cx = layout.contentX(), cy = layout.contentY(), cw = layout.contentW(), ch = layout.contentH();
		GuiContent.Layout content = contentLayout();
		maxScroll = Math.max(0, content.height() - ch);
		int scroll = GuiLayout.clampScroll(scrollPerPage.getOrDefault(selectedPage, 0), content.height(), ch);
		scrollPerPage.put(selectedPage, scroll);
		boolean popupOpen = openDropdown() != null;
		int top = cy - scroll;
		g.enableScissor(cx - 1, cy, cx + cw + 1, cy + ch);
		for (GuiContent.Card card : content.cards()) {
			if (top + card.y() + card.h() < cy || top + card.y() > cy + ch) continue;
			GuiPaint.roundedRectOutlined(g, cx, top + card.y(), cw, card.h(), GuiTheme.CARD_RADIUS,
					GuiTheme.SURFACE, GuiTheme.BORDER);
		}
		int actionIndex = 0;
		for (GuiContent.Placed p : content.rows()) {
			Setting setting = p.setting();
			int x = cx + p.x(), y = top + p.y();
			if (y + p.h() >= cy && y <= cy + ch) {
				if (p.divider()) GuiPaint.hairline(g, x, y, x + p.w(), GuiTheme.DIVIDER);
				if (setting instanceof ToggleSetting toggle) toggle.tickAnimation();
				setting.hover(popupOpen ? -1 : mouseX, popupOpen ? -1 : mouseY);
				boolean hovered = !popupOpen && GuiLayout.hitClipped(mouseX, mouseY, x, y, p.w(), p.h(), cy, cy + ch);
				setting.render(g, font, x, y, p.w(), hovered);
				if (hovered) {
					Component localHelp = setting.tooltipAt(font, mouseX, mouseY, x, y, p.w());
					if (localHelp != null) g.setTooltipForNextFrame(font, localHelp, mouseX, mouseY);
				}
				if (setting instanceof KeyboardAction && actionIndex == keyboardActionIndex)
					GuiPaint.outline(g, x - 4, y + 1, p.w() + 8, p.h() - 2, GuiTheme.ACCENT_BRIGHT);
			} else if (setting instanceof RouteEditorSetting route) route.setFieldsVisible(false);
			if (setting instanceof KeyboardAction) actionIndex++;
		}
		// soft fade where content scrolls under the edges
		int panelClear = GuiPaint.withAlpha(GuiTheme.PANEL, 0);
		if (scroll > 0) g.fillGradient(cx - 1, cy, cx + cw + 1, cy + 10, GuiTheme.PANEL, panelClear);
		if (scroll < maxScroll) g.fillGradient(cx - 1, cy + ch - 10, cx + cw + 1, cy + ch, panelClear, GuiTheme.PANEL);
		for (GuiContent.Placed p : content.rows()) {
			int y = top + p.y();
			if (p.setting() instanceof DropdownSetting d && d.isOpen() && y + p.h() >= cy && y <= cy + ch)
				d.renderPopup(g, font, cx + p.x(), y, p.w(), cy, cy + ch, mouseX, mouseY);
		}
		g.disableScissor();

		// scrollbar in the right margin
		scrollbarX = cx + cw + 4;
		trackTop = cy + 2;
		trackBottom = cy + ch - 2;
		if (maxScroll > 0) {
			int trackH = trackBottom - trackTop;
			barHeight = Math.max(20, (int) ((long) trackH * ch / content.height()));
			int barY = trackTop + (int) ((long) scroll * (trackH - barHeight) / maxScroll);
			boolean hot = scrollbarDragging || GuiLayout.inside(mouseX, mouseY, scrollbarX - 2, trackTop, 7, trackH);
			GuiPaint.roundedRect(g, scrollbarX, barY, 3, barHeight, 1.5f,
					scrollbarDragging ? GuiTheme.ACCENT : hot ? GuiTheme.ACCENT_DIM : GuiTheme.SCROLL_THUMB);
		} else barHeight = 0;
	}

	// ==================================================================== page & layout cache

	private List<Setting> currentSettings() {
		return settingsPerPage.computeIfAbsent(selectedPage, page -> buildSettings(minecraft, page));
	}

	private List<Setting> buildSettings(Minecraft mc, GuiPage page) {
		List<Setting> s = new ArrayList<>();
		switch (page) {
			case MINING_BOT -> macroPages.buildMiningBot(mc, s);
			case ROUTE_WALKER -> macroPages.buildRouteWalker(mc, s);
			case ZEALOT -> macroPages.buildZealot(mc, s);
			case VISUALS -> settingsPages.buildVisuals(s);
			case MISC -> settingsPages.buildMisc(s);
		}
		return s;
	}

	private GuiContent.Layout contentLayout() {
		int cw = layout.contentW();
		if (cachedLayout != null && cachedLayoutPage == selectedPage
				&& cachedLayoutWidth == cw && cachedLayoutRevision == contentRevision) {
			return cachedLayout;
		}
		cachedLayout = GuiContent.layout(currentSettings(), cw);
		cachedLayoutPage = selectedPage;
		cachedLayoutWidth = cw;
		cachedLayoutRevision = contentRevision;
		return cachedLayout;
	}

	private int contentTop() {
		return layout.contentY() - scrollPerPage.getOrDefault(selectedPage, 0);
	}

	// ==================================================================== input

	@Override public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
		if (event.button() != 0) return super.mouseClicked(event, doubled);
		double mx = event.x(), my = event.y();
		int cx = layout.contentX(), cy = layout.contentY(), cw = layout.contentW(), ch = layout.contentH();
		GuiContent.Layout content = contentLayout();
		int top = contentTop();
		for (GuiContent.Placed p : content.rows()) {
			if (p.setting() instanceof DropdownSetting d && d.isOpen())
				return d.popupClicked(mx, my, event.button(), cx + p.x(), top + p.y(), p.w(), cy, cy + ch);
		}
		if (GuiLayout.inside(mx, my, controlsX(), headerButtonY(), controlsW(), HEADER_BUTTON)) {
			releaseCaptures();
			minecraft.setScreen(new KeyBindsScreen(this, minecraft.options));
			return true;
		}
		if (GuiLayout.inside(mx, my, closeX(), headerButtonY(), HEADER_BUTTON, HEADER_BUTTON)) { onClose(); return true; }
		int nav = GuiLayout.navIndexAt(layout, mx, my, GuiPage.values().length);
		if (nav >= 0) { selectPage(GuiPage.fromIndex(nav)); return true; }
		if (maxScroll > 0 && mx >= scrollbarX - 3 && mx <= scrollbarX + 6
				&& my >= trackTop && my <= trackBottom) {
			scrollbarDragging = true; dragScrollbarTo(my); return true;
		}
		if (!GuiLayout.inside(mx, my, cx, cy, cw, ch)) return super.mouseClicked(event, doubled);
		int clickedAction = 0;
		for (GuiContent.Placed p : content.rows()) {
			Setting setting = p.setting();
			int x = cx + p.x(), y = top + p.y();
			boolean hit = GuiLayout.hitClipped(mx, my, x, y, p.w(), p.h(), cy, cy + ch);
			if (setting instanceof RouteEditorSetting route && hit && route.mouseClickedEvent(event, doubled)) {
				keyboardActionIndex = -1;
				return true;
			}
			if (hit && setting.mouseClicked(mx, my, event.button(), x, y, p.w())) {
				if (setting instanceof KeyboardAction) keyboardActionIndex = clickedAction;
				return true;
			}
			if (setting instanceof KeyboardAction) clickedAction++;
		}
		return super.mouseClicked(event, doubled);
	}

	@Override public boolean mouseReleased(MouseButtonEvent event) {
		if (scrollbarDragging) { scrollbarDragging = false; return true; }
		for (Setting setting : currentSettings()) if (setting.mouseReleased(event.x(), event.y())) return true;
		return super.mouseReleased(event);
	}

	@Override public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (scrollbarDragging) { dragScrollbarTo(event.y()); return true; }
		int top = contentTop();
		for (GuiContent.Placed p : contentLayout().rows()) {
			if (p.setting().mouseDragged(event.x(), event.y(), layout.contentX() + p.x(), top + p.y(), p.w()))
				return true;
		}
		return super.mouseDragged(event, dragX, dragY);
	}

	@Override public boolean mouseScrolled(double mouseX, double mouseY, double sx, double sy) {
		closeDropdowns();
		for (Setting setting : currentSettings())
			if (setting instanceof RouteEditorSetting route) route.releaseFocus();
		int cy = layout.contentY(), ch = layout.contentH();
		int top = contentTop();
		GuiContent.Layout content = contentLayout();
		for (GuiContent.Placed p : content.rows()) {
			int x = layout.contentX() + p.x(), y = top + p.y();
			if (GuiLayout.hitClipped(mouseX, mouseY, x, y, p.w(), p.h(), cy, cy + ch)
					&& p.setting().mouseScrolled(mouseX, mouseY, sy, x, y, p.w())) return true;
		}
		int current = scrollPerPage.getOrDefault(selectedPage, 0) - (int) (sy * SCROLL_STEP);
		scrollPerPage.put(selectedPage, GuiLayout.clampScroll(current, content.height(), ch));
		return true;
	}

	@Override public boolean keyPressed(KeyEvent event) {
		for (Setting setting : currentSettings())
			if (setting instanceof RouteEditorSetting route && route.keyPressed(event)) return true;
		DropdownSetting open = openDropdown();
		if (open != null) return open.keyPressed(event.input());
		List<KeyboardAction> actions = keyboardActions();
		if (event.input() == GLFW.GLFW_KEY_TAB && !actions.isEmpty()) {
			if (keyboardActionIndex < 0) keyboardActionIndex = event.hasShiftDown() ? actions.size() - 1 : 0;
			else keyboardActionIndex = Math.floorMod(
					keyboardActionIndex + (event.hasShiftDown() ? -1 : 1), actions.size());
			scrollKeyboardActionIntoView(keyboardActionIndex);
			return true;
		}
		if ((event.input() == GLFW.GLFW_KEY_ENTER || event.input() == GLFW.GLFW_KEY_KP_ENTER
				|| event.input() == GLFW.GLFW_KEY_SPACE)
				&& keyboardActionIndex >= 0 && keyboardActionIndex < actions.size()) {
			actions.get(keyboardActionIndex).activate();
			return true;
		}
		if (event.input() == GLFW.GLFW_KEY_ESCAPE) {
			onClose(); return true;
		}
		return super.keyPressed(event);
	}

	@Override public boolean charTyped(CharacterEvent event) {
		for (Setting setting : currentSettings())
			if (setting instanceof RouteEditorSetting route && route.charTyped(event)) return true;
		return super.charTyped(event);
	}

	// ==================================================================== state transitions

	private List<KeyboardAction> keyboardActions() {
		List<KeyboardAction> result = new ArrayList<>();
		for (Setting setting : currentSettings()) if (setting instanceof KeyboardAction action) result.add(action);
		return result;
	}

	private void scrollKeyboardActionIntoView(int wanted) {
		GuiContent.Layout content = contentLayout();
		int action = 0;
		for (GuiContent.Placed p : content.rows()) {
			if (!(p.setting() instanceof KeyboardAction)) continue;
			if (action++ != wanted) continue;
			int scroll = scrollPerPage.getOrDefault(selectedPage, 0);
			if (p.y() < scroll) scroll = p.y() - GuiContent.TOP_PAD;
			else if (p.y() + p.h() > scroll + layout.contentH())
				scroll = p.y() + p.h() - layout.contentH() + GuiContent.TOP_PAD;
			scrollPerPage.put(selectedPage, GuiLayout.clampScroll(scroll, content.height(), layout.contentH()));
			return;
		}
	}

	private void selectPage(GuiPage page) {
		if (page == null || page == selectedPage) return;
		for (Setting setting : currentSettings()) {
			setting.mouseReleased(0, 0);
			if (setting instanceof RouteEditorSetting route) route.setFieldsVisible(false);
		}
		scrollbarDragging = false;
		closeDropdowns();
		selectedPage = page;
		keyboardActionIndex = -1;
		clampCurrentScroll();
	}

	private void rebuildPages(GuiPage... pages) {
		boolean affectsActive = false;
		for (GuiPage page : pages) {
			if (page == selectedPage) affectsActive = true;
		}
		if (affectsActive) {
			releaseCaptures();
			keyboardActionIndex = -1;
		}
		for (GuiPage page : pages) {
			List<Setting> removed = settingsPerPage.remove(page);
			if (removed != null) closeDropdowns(removed);
		}
		contentRevision++;
		if (affectsActive) clampCurrentScroll();
	}

	private DropdownSetting openDropdown() {
		for (Setting setting : currentSettings()) {
			if (setting instanceof DropdownSetting d && d.isOpen()) return d;
		}
		return null;
	}

	private void closeDropdowns() { closeDropdowns(currentSettings()); }

	private static void closeDropdowns(List<Setting> settings) {
		for (Setting setting : settings) {
			if (setting instanceof DropdownSetting d) d.closeDropdown();
		}
	}

	private void releaseCaptures() {
		closeDropdowns();
		scrollbarDragging = false;
		for (Setting setting : currentSettings()) {
			setting.mouseReleased(0, 0);
			if (setting instanceof RouteEditorSetting route) route.releaseFocus();
		}
	}

	private void clampCurrentScroll() {
		if (layout == null) return;
		scrollPerPage.put(selectedPage, GuiLayout.clampScroll(
				scrollPerPage.getOrDefault(selectedPage, 0), contentLayout().height(), layout.contentH()));
	}

	private void dragScrollbarTo(double my) {
		if (maxScroll <= 0 || barHeight <= 0 || trackBottom <= trackTop + barHeight) return;
		int usable = trackBottom - trackTop - barHeight;
		int value = (int) ((my - trackTop - barHeight / 2.0) / usable * maxScroll);
		scrollPerPage.put(selectedPage, Math.max(0, Math.min(maxScroll, value)));
	}

	private void confirmClearRoute() {
		int count = routeWalkerController.nodeCount();
		minecraft.setScreen(new ConfirmScreen(confirmed -> {
			minecraft.setScreen(this);
			if (!confirmed) return;
			String error = routeWalkerController.clearRouteChecked();
			if (routeEditor != null) routeEditor.onRouteCleared(error);
			if (error != null) pageContext.notify("Route clear failed — " + error);
			else pageContext.notify("Route cleared");
		}, Component.literal("Clear Route?"),
				Component.literal("Permanently remove all " + count + " route nodes?"),
				Component.literal("Clear Route"), Component.literal("Cancel")));
	}

	@Override public void onClose() {
		releaseCaptures();
		MacroConfig.save();
		minecraft.setScreen(null);
	}

	@Override public boolean isPauseScreen() { return false; }
}
