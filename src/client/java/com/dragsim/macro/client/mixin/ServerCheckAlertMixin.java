package com.dragsim.macro.client.mixin;

import com.dragsim.macro.client.alert.AlertMonitor;
import com.dragsim.macro.client.combat.ZealotController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Feeds server-side staff checks to the alert monitor: teleport / rotate / held-slot / inventory
 * packets (before/after state), velocity applied to the player, effects and damage on the player, server particles
 * and sounds, and staff check text in titles or container names.
 * The handlers first run on the network thread and bail out at ensureRunningOnSameThread, so
 * "before" captures inject after it, and RETURN injections only ever run on the main thread.
 * Every hook guards via {@link AlertMonitor}'s lightweight watch checks before allocating packet data
 * (item copies, Vec3, DamageSource) and always clears captured {@code @Unique} state on exit.
 */
@Mixin(ClientPacketListener.class)
abstract class ServerCheckAlertMixin {
	@Unique
	private static final String ENSURE_SAME_THREAD = "Lnet/minecraft/network/protocol/PacketUtils;"
			+ "ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;"
			+ "Lnet/minecraft/network/PacketProcessor;)V";

	@Unique
	private Vec3 dragsim$posBefore;
	@Unique
	private float dragsim$yawBefore;
	@Unique
	private float dragsim$pitchBefore;
	@Unique
	private int dragsim$slotBefore = -1;
	@Unique
	private ItemStack dragsim$heldBefore;

	@Inject(method = {"handleMovePlayer", "handleRotatePlayer"},
			at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
	private void dragsim$beforeServerMove(CallbackInfo ci) {
		dragsim$posBefore = null;
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesServerMove()) return;
		Player player = Minecraft.getInstance().player;
		if (player == null) return;
		dragsim$posBefore = player.position();
		dragsim$yawBefore = player.getYRot();
		dragsim$pitchBefore = player.getXRot();
	}

	@Inject(method = "handleMovePlayer", at = @At("RETURN"))
	private void dragsim$afterTeleport(CallbackInfo ci) {
		dragsim$reportMove("teleport");
	}

	@Inject(method = "handleRotatePlayer", at = @At("RETURN"))
	private void dragsim$afterRotate(CallbackInfo ci) {
		dragsim$reportMove("rotate");
	}

	@Unique
	private void dragsim$reportMove(String source) {
		Vec3 posBefore = dragsim$posBefore;
		dragsim$posBefore = null;
		if (posBefore == null) return;
		Minecraft mc = Minecraft.getInstance();
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || mc.player == null) return;
		monitor.onServerMove(mc, source, posBefore, mc.player.position(),
				dragsim$yawBefore, dragsim$pitchBefore, mc.player.getYRot(), mc.player.getXRot());
	}

	// Knockback: velocity the server applies to us (staff knockback check, or a hit / explosion).
	@Inject(method = "handleSetEntityMotion", at = @At("TAIL"))
	private void dragsim$afterMotion(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesKnockback()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || packet.id() != mc.player.getId()) return;
		monitor.onServerKnockback(mc, "motion", packet.movement());
	}

	@Inject(method = "handleExplosion", at = @At("TAIL"))
	private void dragsim$afterExplosion(ClientboundExplodePacket packet, CallbackInfo ci) {
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesKnockback()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		packet.playerKnockback().ifPresent(v -> monitor.onServerKnockback(mc, "explosion", v));
	}

	// Effect given to us; whether we already had it is read before the packet is applied.
	@Inject(method = "handleUpdateMobEffect",
			at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
	private void dragsim$beforeMobEffect(ClientboundUpdateMobEffectPacket packet, CallbackInfo ci) {
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesEffect()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || packet.getEntityId() != mc.player.getId()) return;
		monitor.onServerEffect(mc, packet.getEffect(), packet.getEffectAmplifier(), packet.getEffectDurationTicks(),
				mc.player.hasEffect(packet.getEffect()));
	}

	@Inject(method = "handleDamageEvent",
			at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
	private void dragsim$beforeDamage(ClientboundDamageEventPacket packet, CallbackInfo ci) {
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesDamage()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || packet.entityId() != mc.player.getId()) return;
		monitor.onServerDamage(mc, packet.getSource(mc.level));
	}

	// Particles the server shows (a staff check may put some next to you).
	@Inject(method = "handleParticleEvent",
			at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
	private void dragsim$beforeParticles(ClientboundLevelParticlesPacket packet, CallbackInfo ci) {
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesParticles()) return;
		monitor.onServerParticles(Minecraft.getInstance(), packet.getParticle(), packet.getX(), packet.getY(),
				packet.getZ(), packet.getCount());
	}

	// Sounds the server plays (a staff check may play one next to you), at a position or on an entity.
	@Inject(method = "handleSoundEvent",
			at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
	private void dragsim$beforeSound(ClientboundSoundPacket packet, CallbackInfo ci) {
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesSound()) return;
		monitor.onServerSound(Minecraft.getInstance(), packet.getSound().value(), packet.getSource(),
				new Vec3(packet.getX(), packet.getY(), packet.getZ()), null);
	}

	@Inject(method = "handleSoundEntityEvent",
			at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
	private void dragsim$beforeSoundEntity(ClientboundSoundEntityPacket packet, CallbackInfo ci) {
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesSound()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) return;
		Entity entity = mc.level.getEntity(packet.getId());
		if (entity == null) return;
		monitor.onServerSound(mc, packet.getSound().value(), packet.getSource(), entity.position(), entity);
	}

	// Staff check text shown as a title, subtitle or container (terminal) name.
	@Inject(method = "setTitleText", at = @At("TAIL"))
	private void dragsim$afterTitle(ClientboundSetTitleTextPacket packet, CallbackInfo ci) {
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesStaffCheck()) return;
		monitor.onStaffCheckText(Minecraft.getInstance(), "title", packet.text().getString());
	}

	@Inject(method = "setSubtitleText", at = @At("TAIL"))
	private void dragsim$afterSubtitle(ClientboundSetSubtitleTextPacket packet, CallbackInfo ci) {
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesStaffCheck()) return;
		monitor.onStaffCheckText(Minecraft.getInstance(), "subtitle", packet.text().getString());
	}

	// Action bar text (DragSim sends live Mana here via SetActionBarTextPacket, not SystemChat overlay).
	@Inject(method = "setActionBarText", at = @At("TAIL"))
	private void dragsim$afterActionBar(ClientboundSetActionBarTextPacket packet, CallbackInfo ci) {
		if (packet.text() == null) return;
		String text = packet.text().getString();
		ZealotController zealot = ZealotController.get();
		if (zealot != null) {
			zealot.onGameMessage(text, true);
		}
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor != null && monitor.watchesStaffCheck()) {
			monitor.onStaffCheckText(Minecraft.getInstance(), "action bar", text);
		}
	}

	// Server-opened container (the staff check terminal). Opening it stops the macros, so check before.
	@Inject(method = "handleOpenScreen",
			at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
	private void dragsim$beforeOpenScreen(ClientboundOpenScreenPacket packet, CallbackInfo ci) {
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesStaffCheck()) return;
		monitor.onServerOpenScreen(Minecraft.getInstance(), packet.getTitle().getString());
	}

	// Held item replaced or removed by an inventory update from the server.
	@Inject(method = {"handleContainerSetSlot", "handleSetPlayerInventory", "handleContainerContent"},
			at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
	private void dragsim$beforeInventoryUpdate(CallbackInfo ci) {
		dragsim$heldBefore = null;
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesHeldItem()) return;
		Player player = Minecraft.getInstance().player;
		if (player == null) return;
		dragsim$heldBefore = player.getMainHandItem().copy();
	}

	@Inject(method = {"handleContainerSetSlot", "handleSetPlayerInventory", "handleContainerContent"},
			at = @At("RETURN"))
	private void dragsim$afterInventoryUpdate(CallbackInfo ci) {
		ItemStack heldBefore = dragsim$heldBefore;
		dragsim$heldBefore = null;
		if (heldBefore == null) return;
		Minecraft mc = Minecraft.getInstance();
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || mc.player == null) return;
		monitor.onServerHeldItem(mc, heldBefore, mc.player.getMainHandItem());
	}

	@Inject(method = "handleSetHeldSlot",
			at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
	private void dragsim$beforeHeldSlot(CallbackInfo ci) {
		dragsim$slotBefore = -1;
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || !monitor.watchesHeldSlot()) return;
		Player player = Minecraft.getInstance().player;
		if (player == null) return;
		dragsim$slotBefore = player.getInventory().getSelectedSlot();
	}

	@Inject(method = "handleSetHeldSlot", at = @At("RETURN"))
	private void dragsim$afterHeldSlot(CallbackInfo ci) {
		int slotBefore = dragsim$slotBefore;
		dragsim$slotBefore = -1;
		if (slotBefore < 0) return;
		Minecraft mc = Minecraft.getInstance();
		AlertMonitor monitor = AlertMonitor.get();
		if (monitor == null || mc.player == null) return;
		monitor.onServerHeldSlot(mc, slotBefore, mc.player.getInventory().getSelectedSlot());
	}
}
