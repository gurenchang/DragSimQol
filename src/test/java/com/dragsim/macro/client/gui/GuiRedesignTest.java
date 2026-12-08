package com.dragsim.macro.client.gui;

import com.dragsim.macro.client.route.RouteNode;
import com.dragsim.macro.client.route.RouteStore;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class GuiRedesignTest {
	@Test
	void allRequiredLogicalSizesKeepFiveNavRowsAndPositiveContentInsideScreen() {
		assertEquals(5, GuiPage.values().length);
		assertEquals(GuiLayout.MACRO_PAGES, GuiPage.macroPageCount());
		assertNull(GuiPage.fromIndex(-1));
		assertEquals(GuiPage.MINING_BOT, GuiPage.fromIndex(0));
		assertEquals(GuiPage.ZEALOT, GuiPage.fromIndex(2));
		assertEquals(GuiPage.MISC, GuiPage.fromIndex(4));
		assertNull(GuiPage.fromIndex(5));
		for (int[] size : new int[][]{{320, 240}, {426, 240}, {854, 480}}) {
			GuiLayout.Metrics m = GuiLayout.calculate(size[0], size[1]);
			assertTrue(m.windowX() >= 0 && m.windowY() >= 0);
			assertTrue(m.windowX() + m.windowW() <= size[0]);
			assertTrue(m.windowY() + m.windowH() <= size[1]);
			assertTrue(m.contentW() > 0 && m.contentH() > 0);
			int lastNavBottom = GuiLayout.navItemY(m, GuiPage.values().length - 1) + m.navRowH();
			assertTrue(lastNavBottom <= m.windowY() + m.windowH(),
					"all five pages must be reachable at " + size[0] + "x" + size[1]);
		}
	}

	@Test
	void miningTargetControlFitsFirstViewportAtMinimumSize() {
		GuiLayout.Metrics m = GuiLayout.calculate(320, 240);
		var hero = new GuiWidgets.PageActionSetting("Mining Bot", "Mine nearby blocks", null,
				() -> false, () -> "STOPPED", () -> "O", () -> { }, () -> { });
		var header = new GuiWidgets.SectionHeader("Target & aim");
		var target = new GuiWidgets.DropdownSetting("Target Block", "Automatic aim target",
				new String[]{"Obsidian"}, () -> "Obsidian", v -> { });
		GuiContent.Layout content = GuiContent.layout(List.of(hero, header, target), m.contentW());

		assertEquals(GuiWidgets.PageActionSetting.HEIGHT, content.rows().get(0).h());
		var placedTarget = content.rows().get(2);
		assertTrue(placedTarget.y() + placedTarget.h() <= m.contentH(),
				"Target Block dropdown must fit inside the first viewport at 320x240");
	}

	@Test
	void scrollAndPopupStayWithinViewport() {
		assertEquals(0, GuiLayout.clampScroll(-20, 500, 180));
		assertEquals(320, GuiLayout.clampScroll(999, 500, 180));
		int optionCount = 3;
		int popupH = optionCount * GuiWidgets.DropdownSetting.OPTION_H + GuiWidgets.DropdownSetting.POPUP_PAD;
		int popup = GuiWidgets.DropdownSetting.popupY(180, GuiWidgets.DropdownSetting.HEIGHT, optionCount, 40, 220);
		assertTrue(popup >= 40);
		assertTrue(popup + popupH <= 220);
		assertFalse(GuiLayout.hitClipped(20, 20, 10, 10, 100, 30, 50, 200),
				"a scrolled-out route editor must not receive hidden EditBox clicks");
		assertTrue(GuiLayout.hitClipped(20, 55, 10, 40, 100, 30, 50, 200));
	}

	private static GuiWidgets.Setting row(int height) {
		return new GuiWidgets.BasicSetting() {
			@Override public int height() { return height; }
			@Override public void render(net.minecraft.client.gui.GuiGraphicsExtractor g,
					net.minecraft.client.gui.Font font, int x, int y, int w, boolean hovered) { }
			@Override public boolean mouseClicked(double mx, double my, int b, int x, int y, int w) { return false; }
		};
	}

	@Test
	void sectionHeadersGroupRowsIntoPaddedCards() {
		var header = new GuiWidgets.SectionHeader("Drill");
		var a = row(28);
		var b = row(36);
		var segmented = new GuiWidgets.SegmentedSetting(new String[]{"A", "B"}, () -> 0, i -> { });
		var c = row(28);
		GuiContent.Layout layout = GuiContent.layout(List.of(header, a, b, segmented, c), 300);

		assertEquals(2, layout.cards().size(), "header card + untitled card; self-framed rows get no card");
		GuiContent.Card first = layout.cards().get(0);
		var placedA = layout.rows().get(1);
		var placedB = layout.rows().get(2);
		assertEquals(GuiContent.CARD_PAD_X, placedA.x());
		assertEquals(300 - 2 * GuiContent.CARD_PAD_X, placedA.w());
		assertFalse(placedA.divider(), "no divider directly under a section header");
		assertTrue(placedB.divider());
		assertEquals(placedB.y() + placedB.h() + GuiContent.CARD_PAD_BOTTOM, first.y() + first.h());
		var placedSegmented = layout.rows().get(3);
		assertEquals(0, placedSegmented.x());
		assertEquals(300, placedSegmented.w());
		assertEquals(first.y() + first.h() + GuiTheme.CARD_GAP, placedSegmented.y());
		GuiContent.Card last = layout.cards().get(1);
		assertEquals(placedSegmented.y() + placedSegmented.h() + GuiTheme.CARD_GAP, last.y());
		assertEquals(last.y() + last.h() + GuiContent.TOP_PAD, layout.height());
	}

	@Test
	void segmentedSettingWrapsHeightOnFirstLayoutWithoutRender() {
		AtomicInteger selected = new AtomicInteger(0);
		var segmented = new GuiWidgets.SegmentedSetting(
				new String[]{"Targets", "Rotation", "Navigation", "Scythe"}, selected::get, selected::set);
		var follower = row(28);

		GuiContent.Layout wide = GuiContent.layout(List.of(segmented, follower), 300);
		assertEquals(32, wide.rows().get(0).h());

		GuiContent.Layout narrow = GuiContent.layout(List.of(segmented, follower), 200);
		var placedNarrow = narrow.rows().get(0);
		assertEquals(56, placedNarrow.h(), "narrow width must wrap to two rows on frame 1");
		assertTrue(narrow.rows().get(1).y() >= placedNarrow.y() + placedNarrow.h() + GuiTheme.CARD_GAP);

		// Clicking the second row, second column in the 2x2 narrow layout selects index 3 ("Scythe").
		assertTrue(segmented.mouseClicked(150, 30, 0, 0, 0, 200));
		assertEquals(3, selected.get());
		// Clicking in the trailing padding below the buttons must not select anything.
		assertFalse(segmented.mouseClicked(150, 52, 0, 0, 0, 200));
	}

	@Test
	void buttonSettingOnlyActivatesInsideButtonRect() {
		AtomicInteger clicks = new AtomicInteger();
		var button = new GuiWidgets.ButtonSetting("Reset", "Restore default", "Reset", clicks::incrementAndGet);

		assertFalse(button.mouseClicked(20, 18, 0, 0, 0, 200), "clicks on the label side must be ignored");
		assertEquals(0, clicks.get());
		assertTrue(button.mouseClicked(180, 18, 0, 0, 0, 200), "clicks inside the right-hand button must fire");
		assertEquals(1, clicks.get());
	}

	@Test
	void sliderSettingCommitsSnappedValueOnReleaseWithoutTouchingGlobalConfig() {
		AtomicReference<Double> committed = new AtomicReference<>(10.0);
		AtomicInteger writes = new AtomicInteger();
		var slider = new GuiWidgets.SliderSetting("Speed", "desc", 0, 100, 10,
				committed::get, v -> { committed.set(v); writes.incrementAndGet(); }).withScrollAdjustment();

		// Click + drag halfway across track (x=0, w=110 -> track 5..105 -> mx=55 is 50%).
		assertTrue(slider.mouseClicked(55, slider.height() - 12, 0, 0, 0, 110));
		assertEquals(0, writes.get(), "drag previews without writing until release");
		assertTrue(slider.mouseDragged(75, slider.height() - 12, 0, 0, 110));
		assertEquals(0, writes.get());
		assertTrue(slider.mouseReleased(75, slider.height() - 12));
		assertEquals(1, writes.get());
		assertEquals(70.0, committed.get(), 1e-6);

		// Scroll step adjusts by +step.
		assertTrue(slider.mouseScrolled(55, slider.height() - 12, 1.0, 0, 0, 110));
		assertEquals(80.0, committed.get(), 1e-6);
	}

	@Test
	void themeAccentSwitchingUpdatesAllDynamicTokens() {
		try {
			for (GuiTheme.Accent preset : GuiTheme.Accent.values()) {
				GuiTheme.apply(preset);
				assertEquals(preset, GuiTheme.accent());
				assertEquals(GuiTheme.ACCENT, GuiTheme.ESP_TARGET);
				assertEquals(GuiTheme.ACCENT_BRIGHT, GuiTheme.ESP_SPECIAL);
				assertEquals(preset, GuiTheme.Accent.fromName(preset.label));
				assertEquals(preset, GuiTheme.Accent.fromName(preset.name().toLowerCase(Locale.ROOT)));
			}
			GuiTheme.apply(null);
			assertEquals(GuiTheme.Accent.PURPLE, GuiTheme.accent());
			assertEquals(GuiTheme.Accent.PURPLE, GuiTheme.Accent.fromName("unknown"));
		} finally {
			GuiTheme.apply(GuiTheme.Accent.PURPLE);
		}
	}

	@Test
	void coordinateInputRejectsNonFiniteAndAcceptsSignedDecimals() {
		assertFalse(RouteCoordinateInput.parse("NaN", "64", "0").valid());
		assertFalse(RouteCoordinateInput.parse("1", "Infinity", "2").valid());
		assertFalse(RouteCoordinateInput.parse("", "64", "0").valid());
		assertFalse(RouteCoordinateInput.parse("abc", "64", "0").valid());
		var parsed = RouteCoordinateInput.parse(" -12.5 ", "64", "+3.25");
		assertTrue(parsed.valid());
		assertEquals(-12.5, parsed.x());
		assertEquals(64.0, parsed.y());
		assertEquals(3.25, parsed.z());
	}

	@Test
	void routeSaveFailureLeavesLiveNodesAndSelectionStable() {
		List<RouteNode> live = new ArrayList<>(List.of(new RouteNode(1, 2, 3)));
		List<RouteNode> edited = List.of(new RouteNode(4, 5, 6));
		assertFalse(RouteStore.replaceAfterSave(live, edited, () -> false));
		assertEquals(List.of(new RouteNode(1, 2, 3)), live);
		assertEquals(0, RouteEditorSetting.clampSelection(3, live.size()));
		assertEquals(-1, RouteEditorSetting.clampSelection(0, 0));
	}
}
