package com.dragsim.macro.client.mixin;

import com.dragsim.macro.client.mining.MiningBotController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Observes accepted vanilla startDestroyBlock calls without issuing packets. */
@Mixin(MultiPlayerGameMode.class)
abstract class MiningBotBreakObservationMixin {
	@Shadow private boolean isDestroying;
	@Shadow private BlockPos destroyBlockPos;

	@Unique private BlockState dragsim$startPreState;
	@Unique private boolean dragsim$startWasDestroying;
	@Unique private BlockPos dragsim$startPreviousPos;

	@Unique private boolean dragsim$stopWasDestroying;
	@Unique private BlockPos dragsim$stopPreviousPos;

	@Inject(method = "startDestroyBlock", at = @At("HEAD"))
	private void dragsim$capturePreState(BlockPos pos, Direction face, CallbackInfoReturnable<Boolean> cir) {
		Minecraft mc = Minecraft.getInstance();
		dragsim$startPreState = mc.level == null ? null : mc.level.getBlockState(pos);
		dragsim$startWasDestroying = isDestroying;
		dragsim$startPreviousPos = destroyBlockPos;
	}

	@Inject(method = "startDestroyBlock", at = @At("RETURN"))
	private void dragsim$observeAcceptedStart(BlockPos pos, Direction face,
			CallbackInfoReturnable<Boolean> cir) {
		BlockState preState = dragsim$startPreState;
		boolean wasDestroying = dragsim$startWasDestroying;
		BlockPos previousPos = dragsim$startPreviousPos;
		dragsim$startPreState = null;
		dragsim$startWasDestroying = false;
		dragsim$startPreviousPos = null;
		if (!cir.getReturnValueZ()) return;
		MiningBotController bot = MiningBotController.get();
		if (bot != null) {
			bot.onVanillaStartDestroyBlock(Minecraft.getInstance(), pos, preState, wasDestroying, previousPos);
		}
	}

	@Inject(method = "stopDestroyBlock", at = @At("HEAD"))
	private void dragsim$captureStop(CallbackInfo ci) {
		dragsim$stopWasDestroying = isDestroying;
		dragsim$stopPreviousPos = destroyBlockPos;
	}

	@Inject(method = "stopDestroyBlock", at = @At("RETURN"))
	private void dragsim$observeStop(CallbackInfo ci) {
		boolean wasDestroying = dragsim$stopWasDestroying;
		BlockPos stoppedPos = dragsim$stopPreviousPos;
		dragsim$stopWasDestroying = false;
		dragsim$stopPreviousPos = null;
		if (!wasDestroying || isDestroying) return;
		MiningBotController bot = MiningBotController.get();
		if (bot != null) bot.onVanillaDestroyStopped(stoppedPos);
	}
}
