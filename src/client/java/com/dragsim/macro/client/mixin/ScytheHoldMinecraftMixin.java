package com.dragsim.macro.client.mixin;

import com.dragsim.macro.client.combat.AutoClicker;
import com.dragsim.macro.client.combat.ZealotController;
import com.dragsim.macro.client.mining.MiningBotAttackPolicy;
import com.dragsim.macro.client.mining.MiningBotController;
import com.dragsim.macro.client.route.RouteWalkerController;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Local pause/input gating only; never alters packet cadence or sends extra packets. */
@Mixin(Minecraft.class)
abstract class ScytheHoldMinecraftMixin {
	@Inject(method = "pauseIfInactive", at = @At("HEAD"), cancellable = true)
	private void dragsim$keepBackgroundHoldRunning(CallbackInfo ci) {
		Minecraft mc = (Minecraft) (Object) this;
		if (ZealotController.shouldSuppressInactivePause(mc)
				|| RouteWalkerController.shouldSuppressInactivePause(mc)
				|| MiningBotController.shouldSuppressInactivePause(mc)) {
			ci.cancel();
		}
	}

	// Hotbar number keys run before the first isUsingItem() check in handleKeybinds.
	@Inject(method = "handleKeybinds", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/player/LocalPlayer;isUsingItem()Z", ordinal = 0))
	private void dragsim$refreshHoldAfterHotbarInput(CallbackInfo ci) {
		Minecraft mc = (Minecraft) (Object) this;
		RouteWalkerController holder = RouteWalkerController.get();
		if (holder != null) {
			holder.refreshAfterHotbar(mc);
		}
		MiningBotController miningBot = MiningBotController.get();
		if (miningBot != null) {
			miningBot.refreshBeforeAttack(mc);
		}
	}

	/**
	 * Auto Clicker drops vanilla's 10-tick air-swing miss cooldown so air clicks keep swinging.
	 * Mining Bot uses vanilla continueAttack, so click-queue startAttack is suppressed.
	 */
	@Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
	private void dragsim$beforeStartAttack(CallbackInfoReturnable<Boolean> cir) {
		Minecraft mc = (Minecraft) (Object) this;
		AutoClicker.beforeStartAttack(mc);
		MiningBotController bot = MiningBotController.get();
		if (bot != null && bot.isActive()) {
			cir.setReturnValue(false);
		}
	}

	/** Always lets vanilla continueAttack run; only replaces whether destruction may continue. */
	@ModifyArg(method = "handleKeybinds", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/Minecraft;continueAttack(Z)V"), index = 0)
	private boolean dragsim$miningBotGateContinuousAttack(boolean vanillaContinue) {
		MiningBotController bot = MiningBotController.get();
		if (bot == null || !bot.isActive()) return vanillaContinue;
		return MiningBotAttackPolicy.gate(true, vanillaContinue,
				bot.allowVanillaAttack((Minecraft) (Object) this));
	}
}
