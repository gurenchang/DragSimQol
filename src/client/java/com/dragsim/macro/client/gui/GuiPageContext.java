package com.dragsim.macro.client.gui;

import com.dragsim.macro.client.combat.ZealotController;
import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.core.MacroNotifications;
import com.dragsim.macro.client.gui.GuiWidgets.DropdownSetting;
import com.dragsim.macro.client.gui.GuiWidgets.SectionHeader;
import com.dragsim.macro.client.gui.GuiWidgets.Setting;
import com.dragsim.macro.client.gui.GuiWidgets.SliderSetting;
import com.dragsim.macro.client.gui.GuiWidgets.ToggleSetting;
import com.dragsim.macro.client.mining.MiningBotController;
import com.dragsim.macro.client.route.RouteWalkerController;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoublePredicate;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.ObjDoubleConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Shared controller references, screen callbacks and concise widget binding factories
 * used by {@link MacroPages} and {@link SettingsPages}.
 */
final class GuiPageContext {
	@FunctionalInterface
	interface BooleanSaveAction {
		boolean apply(boolean value);
	}

	final ZealotController zealotController;
	final RouteWalkerController routeWalkerController;
	final MiningBotController miningBotController;
	private final Supplier<Minecraft> minecraft;
	private final Runnable prepareMacroStart;
	private final Consumer<GuiPage[]> rebuildCallback;
	private final Runnable rebuildActiveCallback;
	private final Supplier<RouteEditorSetting> routeEditorSupplier;

	GuiPageContext(ZealotController zealotController,
			RouteWalkerController routeWalkerController, MiningBotController miningBotController,
			Supplier<Minecraft> minecraft, Runnable prepareMacroStart,
			Consumer<GuiPage[]> rebuildCallback, Runnable rebuildActiveCallback,
			Supplier<RouteEditorSetting> routeEditorSupplier) {
		this.zealotController = zealotController;
		this.routeWalkerController = routeWalkerController;
		this.miningBotController = miningBotController;
		this.minecraft = minecraft;
		this.prepareMacroStart = prepareMacroStart;
		this.rebuildCallback = rebuildCallback;
		this.rebuildActiveCallback = rebuildActiveCallback;
		this.routeEditorSupplier = routeEditorSupplier;
	}

	Minecraft mc() { return minecraft.get(); }
	void prepareMacroStart() { prepareMacroStart.run(); }
	void rebuild(GuiPage... pages) { rebuildCallback.accept(pages); }
	void rebuildActive() { rebuildActiveCallback.run(); }
	RouteEditorSetting routeEditor() { return routeEditorSupplier.get(); }

	// ==================================================================== widget factories

	Setting header(String title) {
		return new SectionHeader(title);
	}

	DropdownSetting dropdown(String name, String description, String[] options,
			Supplier<String> getter, Consumer<String> setter) {
		return new DropdownSetting(name, description, options, getter, setter);
	}

	ToggleSetting configToggle(String name, String description,
			Predicate<MacroConfig> getter, BiConsumer<MacroConfig, Boolean> setter) {
		return new ToggleSetting(name, description,
				() -> getter.test(MacroConfig.get()),
				v -> updateConfig(c -> setter.accept(c, v)));
	}

	ToggleSetting configToggleRebuild(String name, String description,
			Predicate<MacroConfig> getter, BiConsumer<MacroConfig, Boolean> setter) {
		return new ToggleSetting(name, description,
				() -> getter.test(MacroConfig.get()),
				v -> { updateConfig(c -> setter.accept(c, v)); rebuildActive(); });
	}

	SliderSetting configSlider(String name, String description, double min, double max, double step,
			ToDoubleFunction<MacroConfig> getter, ObjDoubleConsumer<MacroConfig> setter,
			Function<Double, String> formatter) {
		return new SliderSetting(name, description, min, max, step,
				() -> getter.applyAsDouble(MacroConfig.get()),
				v -> updateConfig(c -> setter.accept(c, v)),
				formatter);
	}

	ToggleSetting checkedToggle(String name, String description, BooleanSupplier getter, BooleanSaveAction setter) {
		return checkedToggle(name, description, name, getter, setter);
	}

	ToggleSetting checkedToggle(String name, String description, String saveLabel,
			BooleanSupplier getter, BooleanSaveAction setter) {
		return new ToggleSetting(name, description, getter, v -> saveResult(setter.apply(v), saveLabel));
	}

	ToggleSetting checkedToggleRebuild(String name, String description,
			BooleanSupplier getter, BooleanSaveAction setter) {
		return new ToggleSetting(name, description, getter, v -> {
			saveResult(setter.apply(v), name);
			rebuildActive();
		});
	}

	SliderSetting checkedSlider(String name, String description, String saveLabel,
			double min, double max, double step, DoubleSupplier getter, DoublePredicate setter,
			Function<Double, String> formatter) {
		return new SliderSetting(name, description, min, max, step, getter,
				v -> saveResult(setter.test(v), saveLabel), formatter);
	}

	// ==================================================================== shared helpers

	void updateConfig(Consumer<MacroConfig> change) {
		change.accept(MacroConfig.get());
		MacroConfig.save();
	}

	void saveResult(boolean ok, String setting) {
		if (!ok) notify("Could not save " + setting + " — check the log");
	}

	void notify(String text) {
		MacroNotifications.send(mc(), "[DragSim] " + text);
	}

	String keyName(String id) {
		Minecraft client = mc();
		for (KeyMapping mapping : client.options.keyMappings)
			if (id.equals(mapping.getName())) return mapping.getTranslatedKeyMessage().getString();
		return "Unbound";
	}

	static String stopped(String reason) {
		return reason == null || reason.isBlank() || "-".equals(reason) ? "STOPPED" : "STOPPED · " + reason;
	}
}
