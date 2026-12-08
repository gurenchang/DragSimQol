package com.dragsim.macro.client.gui;

/**
 * Navigation pages of {@link DragsimMacroScreen}, ordered to match the sidebar.
 * Macro pages come first, followed by Settings pages.
 */
public enum GuiPage {
	MINING_BOT("Mining Bot", Group.MACROS),
	ROUTE_WALKER("Route Walker", Group.MACROS),
	ZEALOT("Zealot Bot", Group.MACROS),
	VISUALS("Visuals", Group.SETTINGS),
	MISC("Misc", Group.SETTINGS);

	public enum Group {
		MACROS("Macros"),
		SETTINGS("Settings");

		private final String label;

		Group(String label) {
			this.label = label;
		}

		public String label() { return label; }
	}

	private static final GuiPage[] ALL = values();
	private static final int MACRO_COUNT = countMacros();

	private final String label;
	private final Group group;

	GuiPage(String label, Group group) {
		this.label = label;
		this.group = group;
	}

	public String label() { return label; }
	public Group group() { return group; }
	public String groupLabel() { return group.label(); }
	public boolean isMacro() { return group == Group.MACROS; }

	/** Resolved on demand so pure-logic tests can inspect pages without loading texture icons. */
	public GuiPaint.Icon icon() {
		return switch (this) {
			case MINING_BOT -> GuiPaint.Icon.PICKAXE;
			case ROUTE_WALKER -> GuiPaint.Icon.ROUTE;
			case ZEALOT -> GuiPaint.Icon.SWORD;
			case VISUALS -> GuiPaint.Icon.EYE;
			case MISC -> GuiPaint.Icon.BELL;
		};
	}

	public static int macroPageCount() { return MACRO_COUNT; }

	public static GuiPage fromIndex(int index) {
		return index >= 0 && index < ALL.length ? ALL[index] : null;
	}

	private static int countMacros() {
		int count = 0;
		for (GuiPage page : ALL) if (page.isMacro()) count++;
		return count;
	}
}
