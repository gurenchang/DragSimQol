package com.dragsim.macro.client.alert;

import com.dragsim.macro.client.core.MacroClock;
import com.dragsim.macro.client.core.MacroConfig;
import com.dragsim.macro.client.core.MacroLogger;
import com.dragsim.macro.client.core.MacroToasts;
import com.dragsim.macro.client.gui.DragsimMacroScreen;
import com.dragsim.macro.client.mining.MiningBotController;
import com.dragsim.macro.client.mining.MiningBotStats;
import com.dragsim.macro.client.mining.MiningBotTarget;
import com.dragsim.macro.client.render.AlertFlash;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Watches for nearby players, chat mentions, staff checks, entities spawned and items dropped next to you, blocks swapped next to
 * you, server particles and sounds next to you, the Mining Bot no longer mining, harmful effects, damage, world changes and server-forced teleports / view changes / hotbar slot and held
 * item changes / knockback, and raises desktop notifications. Also tells you when the Mining Bot or Route Walker
 * stopped by itself (out of fuel, stuck, a GUI the server opened ...) unless an alert already said why.
 */
public final class AlertMonitor {
	private static final int SCAN_INTERVAL_TICKS = 10;
	/** A fresh player (join / respawn / server switch) gets its spawn position from the server; not a check. */
	private static final int SERVER_MOVE_GRACE_TICKS = 40;
	/** After the macro itself uses a teleport item (AOTE/AOTV), the server's position packet is expected. */
	static final long EXPECTED_TELEPORT_MS = 1_200;
	/** Max plausible distance of an own AOTE/AOTV teleport (blocks); farther TPs still alert immediately. */
	static final double EXPECTED_TELEPORT_MAX_DIST = 15.0;
	/** Slowest server-applied velocity (blocks/tick) that counts as a knockback check. */
	private static final double KNOCKBACK_MIN_SPEED = 0.1;
	/** Server block changes within this distance of the player count as next to you (mining reach plus a margin). */
	private static final double BLOCK_CHANGE_RADIUS = 6.0;
	/**
	 * Server particles within this distance of your eyes count as shown to you. Replays of normal play had none
	 * closer than ~70 blocks while mining (only the altar's portal particles).
	 */
	private static final double PARTICLE_RADIUS = 12.0;
	/** Server sounds within this distance of your eyes count as played to you (vanilla's default hearing range). */
	private static final double SOUND_RADIUS = 16.0;
	/** A sound this close to a mob (Zealot, Watcher ...) is that mob's. */
	private static final double SOUND_MOB_RADIUS = 2.0;
	/**
	 * Mining Bot running with blocks to mine but none mined for this long. Normal sessions (3.6 h): 99.9% of gaps
	 * under 1.6 s; the 4-7 s ones were all drill refuels (out of fuel right after a break, next break 0.4-1.8 s
	 * after the refuel), so the clock waits while the drill is busy.
	 */
	private static final long MINING_STALL_MS = 3_000;
	/** Same with nothing left to mine: waiting for the regen took up to 9.2 s. */
	private static final long MINING_STALL_NO_TARGET_MS = 15_000;
	/** Wait this long after a stop for the alert that explains it (the world change one comes a tick later). */
	private static final long STOP_SETTLE_MS = 1_000;
	/** A sticky alert this soon before the stop (staff check text, server GUI) already told you. */
	private static final long STOP_EXPLAINED_MS = 5_000;
	private static final String TITLE = "Minecraft";

	private final PlayerAlertPolicy policy = new PlayerAlertPolicy();
	private final AlertCooldowns cooldowns = new AlertCooldowns();
	private final EntitySpawnBuffer spawnBuffer = new EntitySpawnBuffer();
	private final BooleanSupplier macroRunning;
	/** Mining Bot / Route Walker. Combat is left out: mobs and damage holograms spawn around you all the time. */
	private final BooleanSupplier miningRunning;
	private Object lastLevel;
	private int ticks;
	/** Session start / last mined block time the stall alert already fired for; re-arms when it changes. */
	private long stallAlertedFor = Long.MIN_VALUE;
	/** Last tick the drill was busy (refuel, ability): the stall clock restarts from here. */
	private long drillBusyAt = Long.MIN_VALUE;
	/** Level and player seen on the last tick a macro ran; null while none runs. */
	private Object watchLevel;
	private Object watchPlayer;
	private static final ExpectedTeleportGate expectedTeleports = new ExpectedTeleportGate();
	private static long lastRaise = Long.MIN_VALUE;
	private static String lastRaiseTitle = "";
	private static long lastStickyRaise = Long.MIN_VALUE;
	private PendingStop pendingStop;
	private static AlertMonitor instance;

	private record PendingStop(String macro, String reason, String display, long atMs) {
	}

	/**
	 * Tracks macro-initiated short teleports (AOTE/AOTV) as bounded tokens so ONLY the matching
	 * short, zero-rotation position packet is suppressed — rotation alerts and long staff TPs are never silenced.
	 */
	static final class ExpectedTeleportGate {
		private int tokens;
		private long expiresAt = Long.MIN_VALUE;

		synchronized void expect(long nowMs) {
			if (nowMs >= expiresAt) {
				tokens = 0;
			}
			tokens = Math.min(4, tokens + 1);
			expiresAt = nowMs + EXPECTED_TELEPORT_MS;
		}

		synchronized boolean consumeIfExpected(long nowMs, double distance, double rotationChange, double rotThreshold) {
			if (tokens <= 0 || nowMs >= expiresAt) {
				tokens = 0;
				return false;
			}
			// AOTE/AOTV never rotates the player's view and never teleports > 15 blocks.
			if (distance > EXPECTED_TELEPORT_MAX_DIST || rotationChange >= rotThreshold) {
				return false;
			}
			tokens--;
			if (tokens <= 0) {
				expiresAt = Long.MIN_VALUE;
			}
			return true;
		}

		synchronized void reset() {
			tokens = 0;
			expiresAt = Long.MIN_VALUE;
		}
	}

	public AlertMonitor(BooleanSupplier macroRunning, BooleanSupplier miningRunning) {
		this.macroRunning = macroRunning;
		this.miningRunning = miningRunning;
		instance = this;
	}

	public static AlertMonitor get() { return instance; }

	/** Call when the macro itself triggers a teleport (e.g. AOTE), so only that short TP packet is ignored. */
	public static void expectTeleport() {
		expectedTeleports.expect(MacroClock.nowMs());
	}

	// ==================================================================== lightweight packet guards (for mixins)

	public boolean watchesServerMove() {
		MacroConfig c = MacroConfig.get();
		return (c.alertTeleport || c.alertRotation) && macroRunning.getAsBoolean();
	}

	public boolean watchesKnockback() {
		return MacroConfig.get().alertKnockback && macroRunning.getAsBoolean();
	}

	public boolean watchesEffect() {
		return MacroConfig.get().alertEffect && macroRunning.getAsBoolean();
	}

	public boolean watchesDamage() {
		return MacroConfig.get().alertDamage && miningRunning.getAsBoolean() && macroRunning.getAsBoolean();
	}

	public boolean watchesParticles() {
		return MacroConfig.get().alertParticle && miningRunning.getAsBoolean() && macroRunning.getAsBoolean();
	}

	public boolean watchesSound() {
		return MacroConfig.get().alertSound && miningRunning.getAsBoolean() && macroRunning.getAsBoolean();
	}

	public boolean watchesStaffCheck() {
		return MacroConfig.get().alertStaffCheck;
	}

	public boolean watchesHeldItem() {
		return MacroConfig.get().alertHeldItem && macroRunning.getAsBoolean();
	}

	public boolean watchesHeldSlot() {
		return MacroConfig.get().alertHeldSlot && macroRunning.getAsBoolean();
	}

	private boolean isMacroActive(Minecraft mc) {
		return mc != null && mc.player != null && macroRunning.getAsBoolean();
	}

	private boolean isMiningActive(Minecraft mc) {
		return isMacroActive(mc) && miningRunning.getAsBoolean();
	}

	private static boolean inSpawnGrace(Minecraft mc) {
		return mc.player.tickCount < SERVER_MOVE_GRACE_TICKS;
	}

	private void resetWatchState() {
		policy.reset();
		spawnBuffer.clear();
		resetStallState();
	}

	private void resetStallState() {
		drillBusyAt = Long.MIN_VALUE;
		stallAlertedFor = Long.MIN_VALUE;
	}

	private boolean tryAlertWithRepeatLog(AlertCooldowns.Kind kind, String event, String detail) {
		boolean allowed = cooldowns.tryAcquire(kind, MacroClock.nowMs());
		MacroLogger.get().log(event + (allowed ? " " : " (repeat) ") + detail);
		return allowed;
	}

	// ==================================================================== tick & entity spawn monitoring

	/** END_CLIENT_TICK. Only watches while a macro is running. */
	public void tick(Minecraft mc) {
		checkWorldChange(mc);
		flushMacroStop();
		if (mc == null || mc.player == null || mc.level == null || !macroRunning.getAsBoolean()) {
			lastLevel = null;
			resetWatchState();
			return;
		}
		if (mc.level != lastLevel) {
			lastLevel = mc.level;
			resetWatchState();
		}
		flushNewEntities();
		checkMiningStall(mc);
		if (++ticks < SCAN_INTERVAL_TICKS) return;
		ticks = 0;
		MacroConfig config = MacroConfig.get();
		if (!config.alertNearbyPlayer) return;
		List<PlayerAlertPolicy.Seen> seen = new ArrayList<>();
		for (Player other : mc.level.players()) {
			if (other == mc.player || other.isSpectator()) continue;
			seen.add(new PlayerAlertPolicy.Seen(other.getUUID(), other.getName().getString(),
					other.distanceTo(mc.player)));
		}
		List<PlayerAlertPolicy.Seen> alerts = policy.update(seen, config.alertRadius, MacroClock.nowMs());
		if (alerts.isEmpty()) return;
		StringBuilder body = new StringBuilder();
		for (PlayerAlertPolicy.Seen p : alerts) {
			if (!body.isEmpty()) body.append(", ");
			body.append(p.name()).append(String.format(Locale.ROOT, " (%.0fm)", p.distance()));
		}
		String title = alerts.size() == 1 ? "Player nearby" : alerts.size() + " players nearby";
		MacroLogger.get().log("ALERT_NEARBY_PLAYER " + body);
		raise(title, body.toString(), false);
	}

	/**
	 * Main thread, an entity was added to the client level (Fabric ENTITY_LOAD). While the Mining Bot or Route
	 * Walker runs, an entity that appears within the radius (horizontal, so one dropped from the sky counts)
	 * is likely server-spawned next to you, e.g. a staff check casting an ability such as Giant's Sword on you.
	 * Players have their own alert; XP orbs, projectiles and effect clouds are routine and skipped.
	 * Dropped items have their own alert (any macro, combat included): drops go straight to the inventory on this
	 * server, so an item entity is likely dropped by staff. Replays of normal play (mining and combat, 14 recordings,
	 * 2026-10-27..11-01) had none.
	 */
	public void onEntityLoad(Minecraft mc, Entity entity) {
		if (!isMacroActive(mc) || entity == mc.player) return;
		MacroConfig config = MacroConfig.get();
		boolean item = entity instanceof ItemEntity;
		if (item) {
			if (!config.alertItemDrop) return;
		} else {
			if (!config.alertNewEntity || !miningRunning.getAsBoolean()) return;
			if (entity instanceof Player || entity instanceof ExperienceOrb || entity instanceof Projectile
					|| entity instanceof AreaEffectCloud) return;
		}
		double distance = EntitySpawnBuffer.horizontalDistance(mc.player, entity);
		if (distance > (item ? config.alertItemDropRadius : config.alertNewEntityRadius)) return;
		double dy = entity.getY() - mc.player.getY();
		// Join / respawn / server switch: everything around you loads at once.
		if (inSpawnGrace(mc)) {
			MacroLogger.get().log(String.format(Locale.ROOT, "%s_SKIPPED spawn type=%s %.1fm dy=%.1f",
					item ? "ALERT_ITEM_DROP" : "ALERT_NEW_ENTITY", EntityType.getKey(entity.getType()), distance, dy));
			return;
		}
		spawnBuffer.add(entity, entity.position(), distance, dy);
	}

	private void flushNewEntities() {
		List<EntitySpawnBuffer.Entry> due = spawnBuffer.tickAndDrain();
		if (due.isEmpty()) return;
		List<EntitySpawnBuffer.Entry> items = new ArrayList<>();
		due.removeIf(p -> p.entity() instanceof ItemEntity && items.add(p));
		long now = MacroClock.nowMs();
		if (!due.isEmpty()) {
			boolean repeat = !cooldowns.tryAcquire(AlertCooldowns.Kind.NEW_ENTITY, now);
			raiseSpawned(due, repeat, "ALERT_NEW_ENTITY", "Entity spawned nearby", " entities spawned nearby");
		}
		if (!items.isEmpty()) {
			boolean repeat = !cooldowns.tryAcquire(AlertCooldowns.Kind.ITEM_DROP, now);
			raiseSpawned(items, repeat, "ALERT_ITEM_DROP", "Item dropped nearby", " items dropped nearby");
		}
	}

	private void raiseSpawned(List<EntitySpawnBuffer.Entry> spawned, boolean repeat, String event, String titleOne,
			String titleMany) {
		StringBuilder body = new StringBuilder();
		for (EntitySpawnBuffer.Entry p : spawned) {
			MacroLogger.get().log(String.format(Locale.ROOT,
					"%s%s type=%s %s at (%.1f, %.1f, %.1f) %.1fm dy=%.1f",
					event, repeat ? " (repeat)" : "", EntityType.getKey(p.entity().getType()), entityDetail(p.entity()),
					p.spawnPos().x, p.spawnPos().y, p.spawnPos().z, p.distance(), p.dy()));
			if (!body.isEmpty()) body.append(", ");
			body.append(entityLabel(p.entity())).append(String.format(Locale.ROOT, " (%.0fm", p.distance()))
					.append(Math.abs(p.dy()) >= 5 ? String.format(Locale.ROOT, ", %+.0f up)", p.dy()) : ")");
		}
		if (repeat) return;
		raise(spawned.size() == 1 ? titleOne : spawned.size() + titleMany, body.toString(), true);
	}

	/** Short label for the notification: custom name if any, else the entity type (dropped items: item and count). */
	private static String entityLabel(Entity entity) {
		if (entity instanceof ItemEntity drop && !drop.getItem().isEmpty()) {
			return itemLabel(drop.getItem()) + (drop.getItem().getCount() > 1 ? " x" + drop.getItem().getCount() : "");
		}
		if (entity.hasCustomName()) return entity.getCustomName().getString();
		String type = entity.getType().getDescription().getString();
		// Giant's Sword is an item_display of a Golden Sword dropped from ~24 blocks up: name the item.
		if (entity instanceof Display.ItemDisplay display && !display.getItemStack().isEmpty()) {
			return itemLabel(display.getItemStack()) + " (" + type + ")";
		}
		return type;
	}

	/** Log detail: name, held / displayed item, invisibility. */
	static String entityDetail(Entity entity) {
		StringBuilder s = new StringBuilder();
		if (entity.hasCustomName()) s.append("name=\"").append(entity.getCustomName().getString()).append("\" ");
		ItemStack item = ItemStack.EMPTY;
		if (entity instanceof Display.ItemDisplay display) {
			item = display.getItemStack();
		} else if (entity instanceof ItemEntity drop) {
			item = drop.getItem();
		} else if (entity instanceof LivingEntity living) {
			item = living.getMainHandItem();
			if (item.isEmpty()) item = living.getItemBySlot(EquipmentSlot.HEAD);
		}
		if (!item.isEmpty()) s.append("item=").append(itemLabel(item)).append(' ');
		s.append(entity.isInvisible() ? "invisible" : "visible");
		return s.toString();
	}

	// ==================================================================== world change & stall monitoring

	/**
	 * Compares with the last tick a macro ran. The macros stop themselves on a world change or death (often earlier
	 * in this same tick), so this runs before the running check and only needs the previous tick's state.
	 */
	private void checkWorldChange(Minecraft mc) {
		boolean running = mc != null && mc.player != null && mc.level != null && macroRunning.getAsBoolean();
		if (watchLevel != null && MacroConfig.get().alertWorldChange) {
			String change = mc == null || mc.level == null || mc.player == null ? "Disconnected"
					: mc.level != watchLevel ? "World changed"
					: mc.player != watchPlayer ? "Respawned"
					: mc.player.isDeadOrDying() ? "Died" : null;
			if (change != null) {
				String where = mc != null && mc.level != null ? mc.level.dimension().identifier().toString() : "-";
				MacroLogger.get().log("ALERT_WORLD_CHANGE " + change + " level=" + where);
				raise(change + " during macro", "Macro stopped (" + change.toLowerCase(Locale.ROOT) + ")", true, true);
				running = false;
			}
		}
		watchLevel = running ? mc.level : null;
		watchPlayer = running ? mc.player : null;
	}

	/**
	 * Every tick: the Mining Bot runs but has not mined a block for MINING_STALL_MS (MINING_STALL_NO_TARGET_MS
	 * with nothing left to mine), not counting drill refuels / ability clicks. Catches checks that keep the bot
	 * from mining without any other sign: target blocks swapped for look-alikes it can't break, adventure mode,
	 * a barrier in the line of sight, mining speed turned way down. Once per stall.
	 */
	private void checkMiningStall(Minecraft mc) {
		MiningBotController bot = MiningBotController.get();
		if (bot == null || !bot.isActive()) {
			resetStallState();
			return;
		}
		if (!MacroConfig.get().alertMiningStall) return;
		long now = MacroClock.nowMs();
		if (bot.isDrillBusy()) drillBusyAt = now;
		MiningBotStats stats = bot.getStats();
		long idle = stats.idleMs(now);
		if (idle < 0) return;
		long since = Math.max(now - idle, drillBusyAt);
		boolean hasTargets = bot.getCandidateCount() > 0;
		if (now - since < (hasTargets ? MINING_STALL_MS : MINING_STALL_NO_TARGET_MS)) return;
		if (since == stallAlertedFor) return;
		stallAlertedFor = since;
		MacroLogger.get().log(String.format(Locale.ROOT,
				"ALERT_MINING_STALL idle=%dms sinceDrill=%dms candidates=%d mined=%d gameMode=%s held=%s pos=%s",
				idle, now - since, bot.getCandidateCount(), stats.mined(),
				mc.gameMode == null ? "-" : mc.gameMode.getPlayerMode().getName(),
				itemLabel(mc.player.getMainHandItem()), mc.player.blockPosition().toShortString()));
		raise("Mining Bot stalled", String.format(Locale.ROOT, "No block mined for %.0fs%s", (now - since) / 1000.0,
				hasTargets ? "" : " (nothing to mine)"), true, true);
	}

	// ==================================================================== server packet & event checks

	/**
	 * Main thread, before a server block update is applied (ClientLevel.setServerVerifiedBlockState). While the
	 * Mining Bot runs, a block next to you changing into or out of anything other than the target, air or bedrock
	 * (target -> bedrock is a normal regen / area break) is likely a staff block check. Blocks your own mining
	 * broke (End Stone crossed by held Attack, area breaks) and their regens are skipped (OwnMiningTrace).
	 */
	public void onServerBlockUpdate(Minecraft mc, ClientLevel level, BlockPos pos, BlockState newState) {
		if (!MacroConfig.get().alertBlockChange || !isMacroActive(mc) || level != mc.level) return;
		MiningBotController bot = MiningBotController.get();
		if (bot == null || !bot.isActive()) return;
		double distanceSqr = pos.distToCenterSqr(mc.player.position());
		if (distanceSqr > BLOCK_CHANGE_RADIUS * BLOCK_CHANGE_RADIUS) return;
		BlockState oldState = level.getBlockState(pos);
		if (oldState.getBlock() == newState.getBlock()) return;
		MiningBotTarget target = bot.getSelectedTarget();
		if (target.isRoutineBlock(oldState) && target.isRoutineBlock(newState)) return;
		boolean oldMined = oldState.isAir() || oldState.is(Blocks.BEDROCK);
		boolean newMined = newState.isAir() || newState.is(Blocks.BEDROCK);
		boolean own = bot.miningTrace().explains(pos, oldState.getBlock(), oldMined, newState.getBlock(), newMined,
				MacroClock.nowMs());
		String detail = String.format(Locale.ROOT, "%s -> %s at %s (%.1fm)",
				BuiltInRegistries.BLOCK.getKey(oldState.getBlock()), BuiltInRegistries.BLOCK.getKey(newState.getBlock()),
				pos.toShortString(), Math.sqrt(distanceSqr));
		if (inSpawnGrace(mc)) {
			MacroLogger.get().log("ALERT_BLOCK_CHANGE_SKIPPED spawn " + detail);
			return;
		}
		// Your own mining (area breaks included) and the regen afterwards, not a check. See OwnMiningTrace.
		if (own) {
			MacroLogger.get().log("ALERT_BLOCK_CHANGE_SKIPPED own " + detail);
			return;
		}
		if (!tryAlertWithRepeatLog(AlertCooldowns.Kind.BLOCK_CHANGE, "ALERT_BLOCK_CHANGE", detail)) return;
		raise("Block changed next to you", oldState.getBlock().getName().getString() + " -> "
				+ newState.getBlock().getName().getString(), true);
	}

	/**
	 * Main thread, a server particle packet (before it is spawned). While the Mining Bot or Route Walker runs the
	 * server sends no particles near you, so particles next to you are likely a staff check showing an effect
	 * (seen: End Rune particles) to see whether you react. Particles at another player count too.
	 */
	public void onServerParticles(Minecraft mc, ParticleOptions particle, double x, double y, double z, int count) {
		if (!MacroConfig.get().alertParticle || !isMiningActive(mc)) return;
		Vec3 eyes = mc.player.getEyePosition();
		double dx = x - eyes.x, dy = y - eyes.y, dz = z - eyes.z;
		double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
		if (distance > PARTICLE_RADIUS) return;
		String detail = String.format(Locale.ROOT, "type=%s count=%d at (%.1f, %.1f, %.1f) %.1fm dy=%.1f",
				BuiltInRegistries.PARTICLE_TYPE.getKey(particle.getType()), count, x, y, z, distance, dy);
		if (inSpawnGrace(mc)) {
			MacroLogger.get().log("ALERT_PARTICLE_SKIPPED spawn " + detail);
			return;
		}
		if (!tryAlertWithRepeatLog(AlertCooldowns.Kind.PARTICLE, "ALERT_PARTICLE", detail)) return;
		raise("Particles next to you", String.format(Locale.ROOT, "%s (%.0fm)",
				BuiltInRegistries.PARTICLE_TYPE.getKey(particle.getType()).getPath(), distance), true);
	}

	/**
	 * Main thread, a server sound at a position (entity == null) or on an entity, before it plays. While the Mining
	 * Bot or Route Walker runs the server only sends mining sounds (PlayerAlertPolicy.isMiningSound), so another
	 * sound next to you is likely a staff check playing one to see whether you react. Mob sounds are skipped.
	 */
	public void onServerSound(Minecraft mc, SoundEvent sound, SoundSource source, Vec3 at, Entity entity) {
		if (!MacroConfig.get().alertSound || !isMiningActive(mc) || mc.level == null) return;
		String path = sound.location().getPath();
		if (PlayerAlertPolicy.isMiningSound(path)) return;
		Vec3 eyes = mc.player.getEyePosition();
		double distance = at.distanceTo(eyes);
		if (distance > SOUND_RADIUS) return;
		String detail = String.format(Locale.ROOT, "sound=%s source=%s%s at (%.1f, %.1f, %.1f) %.1fm dy=%.1f",
				sound.location(), source.getName(), entity == null ? "" : " entity=" + EntityType.getKey(entity.getType()),
				at.x, at.y, at.z, distance, at.y - eyes.y);
		if (inSpawnGrace(mc)) {
			MacroLogger.get().log("ALERT_SOUND_SKIPPED spawn " + detail);
			return;
		}
		boolean isMobSound = entity != null
				? (entity instanceof LivingEntity && !(entity instanceof Player))
				: nearestMob(mc, at) != null;
		if (isMobSound) {
			MacroLogger.get().log("ALERT_SOUND_SKIPPED mob " + detail);
			return;
		}
		if (!tryAlertWithRepeatLog(AlertCooldowns.Kind.SOUND, "ALERT_SOUND", detail)) return;
		raise("Sound next to you", String.format(Locale.ROOT, "%s (%.0fm)", path, distance), true);
	}

	/** Nearest non-player living entity within SOUND_MOB_RADIUS of the point, or null. */
	private static LivingEntity nearestMob(Minecraft mc, Vec3 at) {
		AABB box = new AABB(at, at).inflate(SOUND_MOB_RADIUS);
		List<LivingEntity> mobs = mc.level.getEntitiesOfClass(LivingEntity.class, box, e -> !(e instanceof Player));
		LivingEntity nearest = null;
		double bestDistSqr = Double.POSITIVE_INFINITY;
		for (LivingEntity mob : mobs) {
			double d2 = mob.position().distanceToSqr(at);
			if (d2 < bestDistSqr) {
				bestDistSqr = d2;
				nearest = mob;
			}
		}
		return nearest;
	}

	/**
	 * Main thread, before a server effect packet for the local player is applied. Alerts when a harmful effect
	 * (blindness, levitation, slowness, mining fatigue ...) is newly given; refreshing one you already have doesn't count.
	 */
	public void onServerEffect(Minecraft mc, Holder<MobEffect> effect, int amplifier, int durationTicks, boolean alreadyActive) {
		if (!MacroConfig.get().alertEffect || !isMacroActive(mc) || alreadyActive) return;
		String detail = String.format(Locale.ROOT, "%s %s level %d for %.1fs", effect.getRegisteredName(),
				effect.value().getCategory(), amplifier + 1, durationTicks / 20.0);
		if (effect.value().getCategory() != MobEffectCategory.HARMFUL) {
			MacroLogger.get().log("ALERT_EFFECT_SKIPPED not harmful " + detail);
			return;
		}
		if (inSpawnGrace(mc)) {
			MacroLogger.get().log("ALERT_EFFECT_SKIPPED spawn " + detail);
			return;
		}
		if (!tryAlertWithRepeatLog(AlertCooldowns.Kind.EFFECT, "ALERT_EFFECT", detail)) return;
		raise("Effect given by server", String.format(Locale.ROOT, "%s %d (%.0fs)",
				effect.value().getDisplayName().getString(), amplifier + 1, durationTicks / 20.0), false);
	}

	/**
	 * Main thread, a damage event for the local player. While the Mining Bot or Route Walker runs nothing should
	 * hurt you, so any damage alerts (combat is left out: zealots hit you all the time).
	 */
	public void onServerDamage(Minecraft mc, DamageSource source) {
		if (!MacroConfig.get().alertDamage || !isMiningActive(mc)) return;
		Entity attacker = source.getEntity() != null ? source.getEntity() : source.getDirectEntity();
		String detail = source.getMsgId() + ", " + (attacker == null ? "no attacker"
				: attacker.getName().getString() + " (" + EntityType.getKey(attacker.getType()) + ")");
		if (inSpawnGrace(mc)) {
			MacroLogger.get().log("ALERT_DAMAGE_SKIPPED spawn " + detail);
			return;
		}
		String logDetail = detail + String.format(Locale.ROOT, " health=%.1f", mc.player.getHealth());
		if (!tryAlertWithRepeatLog(AlertCooldowns.Kind.DAMAGE, "ALERT_DAMAGE", logDetail)) return;
		raise("Took damage while mining", detail, false);
	}

	/** Chat or system message text received from the server. */
	public void onMessage(Minecraft mc, String text) {
		if (mc == null || mc.getUser() == null) return;
		PlayerAlertPolicy.Chat kind = PlayerAlertPolicy.classifyChat(text, mc.getUser().getName());
		if (kind == PlayerAlertPolicy.Chat.INSTANCE) {
			onInstanceChat(text);
			return;
		}
		if (!MacroConfig.get().alertMention || !macroRunning.getAsBoolean()) return;
		if (kind == PlayerAlertPolicy.Chat.NONE) return;
		if (!cooldowns.tryAcquire(AlertCooldowns.Kind.CHAT, MacroClock.nowMs())) return;
		String title = kind == PlayerAlertPolicy.Chat.DIRECT_MESSAGE ? "Direct message" : "You were mentioned";
		MacroLogger.get().log("ALERT_CHAT kind=" + kind);
		raise(title, text, false);
	}

	/**
	 * Instance chat ("Instance > [RANK] name: ..."): only staff can talk to you there, so it counts as a staff check.
	 * Only while a macro runs: without one it is just staff talking to you while you play.
	 */
	private void onInstanceChat(String text) {
		if (!MacroConfig.get().alertStaffCheck || !macroRunning.getAsBoolean()) return;
		if (!tryAlertWithRepeatLog(AlertCooldowns.Kind.INSTANCE_CHAT, "ALERT_INSTANCE_CHAT", "text=" + text)) return;
		raise("Staff instance chat", text, true, true);
	}

	/**
	 * Main thread, after a server teleport (source "teleport") or rotate packet (source "rotate")
	 * was applied to the local player. A rotate packet has fromPos == toPos.
	 */
	public void onServerMove(Minecraft mc, String source, Vec3 fromPos, Vec3 toPos,
			float fromYaw, float fromPitch, float toYaw, float toPitch) {
		MacroConfig config = MacroConfig.get();
		if (!isMacroActive(mc) || (!config.alertTeleport && !config.alertRotation)) return;
		long now = MacroClock.nowMs();
		double distance = fromPos.distanceTo(toPos);
		double change = PlayerAlertPolicy.rotationChange(fromYaw, fromPitch, toYaw, toPitch);
		boolean expectedTp = expectedTeleports.consumeIfExpected(now, distance, change, config.alertRotationThreshold);
		boolean teleported = config.alertTeleport && !expectedTp && distance >= config.alertTeleportThreshold;
		// Own teleports (AOTE/AOTV) never rotate the camera — never suppress server rotation alerts.
		boolean rotated = config.alertRotation && change >= config.alertRotationThreshold;
		if (!teleported && !rotated) {
			if (expectedTp && distance > 0) {
				MacroLogger.get().log(String.format(Locale.ROOT,
						"ALERT_TELEPORT_SKIPPED expected %.1fm view %.0f°", distance, change));
			}
			return;
		}
		String detail = String.format(Locale.ROOT,
				"%s %.1fm (%.1f, %.1f, %.1f -> %.1f, %.1f, %.1f) view %.0f° (yaw %.1f -> %.1f, pitch %.1f -> %.1f)",
				source, distance, fromPos.x, fromPos.y, fromPos.z, toPos.x, toPos.y, toPos.z,
				change, fromYaw, toYaw, fromPitch, toPitch);
		if (inSpawnGrace(mc)) {
			MacroLogger.get().log("ALERT_SERVER_MOVE_SKIPPED spawn " + detail);
			return;
		}
		if (!cooldowns.tryAcquire(AlertCooldowns.Kind.SERVER_MOVE, now)) return;
		String title = teleported && rotated ? "Teleported and rotated by server"
				: teleported ? "Teleported by server" : "View rotated by server";
		String body = (teleported ? String.format(Locale.ROOT, "Moved %.1f blocks", distance) : "")
				+ (teleported && rotated ? ", " : "")
				+ (rotated ? String.format(Locale.ROOT, "view turned %.0f°", change) : "");
		MacroLogger.get().log((teleported ? "ALERT_TELEPORT " : "ALERT_ROTATION ") + detail);
		raise(title, body, false);
	}

	/** Main thread, after a server held-slot packet was applied. The macro's own slot switches never come here. */
	public void onServerHeldSlot(Minecraft mc, int fromSlot, int toSlot) {
		if (!MacroConfig.get().alertHeldSlot || !isMacroActive(mc) || fromSlot == toSlot) return;
		String detail = String.format(Locale.ROOT, "Slot %d -> %d (%s)", fromSlot + 1, toSlot + 1,
				mc.player.getInventory().getItem(toSlot).getHoverName().getString());
		if (inSpawnGrace(mc)) {
			MacroLogger.get().log("ALERT_HELD_SLOT_SKIPPED spawn " + detail);
			return;
		}
		if (!cooldowns.tryAcquire(AlertCooldowns.Kind.HELD_SLOT, MacroClock.nowMs())) return;
		MacroLogger.get().log("ALERT_HELD_SLOT " + detail);
		raise("Hotbar slot changed by server", detail, false);
	}

	/**
	 * Main thread, after a server inventory update. Alerts when the held item becomes a different item
	 * (type or name) or disappears; count, durability and lore updates (drill fuel etc.) don't count.
	 */
	public void onServerHeldItem(Minecraft mc, ItemStack before, ItemStack after) {
		if (!MacroConfig.get().alertHeldItem || !isMacroActive(mc) || sameHeldItem(before, after)) return;
		String detail = String.format(Locale.ROOT, "Slot %d: %s -> %s",
				mc.player.getInventory().getSelectedSlot() + 1, itemLabel(before), itemLabel(after));
		if (inSpawnGrace(mc)) {
			MacroLogger.get().log("ALERT_HELD_ITEM_SKIPPED spawn " + detail);
			return;
		}
		if (!cooldowns.tryAcquire(AlertCooldowns.Kind.HELD_ITEM, MacroClock.nowMs())) return;
		MacroLogger.get().log("ALERT_HELD_ITEM " + detail);
		raise("Held item changed by server", detail, false);
	}

	private static boolean sameHeldItem(ItemStack a, ItemStack b) {
		if (a.isEmpty() || b.isEmpty()) return a.isEmpty() == b.isEmpty();
		return ItemStack.isSameItem(a, b) && a.getHoverName().getString().equals(b.getHoverName().getString());
	}

	private static String itemLabel(ItemStack stack) {
		return stack.isEmpty() ? "(empty)" : stack.getHoverName().getString();
	}

	/**
	 * Main thread, velocity the server applied to the local player (motion packet or explosion knockback).
	 * Knockback from a hit is excluded: the damage event arrives first and sets hurtTime.
	 */
	public void onServerKnockback(Minecraft mc, String source, Vec3 velocity) {
		if (!MacroConfig.get().alertKnockback || !isMacroActive(mc)) return;
		double speed = velocity.length();
		if (mc.player.isPassenger() || speed < KNOCKBACK_MIN_SPEED) return;
		String detail = String.format(Locale.ROOT, "%s (%.2f, %.2f, %.2f) %.2f b/t",
				source, velocity.x, velocity.y, velocity.z, speed);
		if (inSpawnGrace(mc)) {
			MacroLogger.get().log("ALERT_KNOCKBACK_SKIPPED spawn " + detail);
			return;
		}
		if (mc.player.hurtTime > 0) {
			MacroLogger.get().log("ALERT_KNOCKBACK_SKIPPED hurt " + detail);
			return;
		}
		if (!cooldowns.tryAcquire(AlertCooldowns.Kind.KNOCKBACK, MacroClock.nowMs())) return;
		MacroLogger.get().log("ALERT_KNOCKBACK " + detail);
		raise("Knockback without damage",
				String.format(Locale.ROOT, "Pushed at %.2f blocks/tick (%s)", speed, source), false);
	}

	/**
	 * Server text (chat, action bar, title, container name) that may announce a staff check.
	 * Not gated on a running macro: the check's GUI stops the macros, and the alert matters most then.
	 */
	public void onStaffCheckText(Minecraft mc, String source, String text) {
		if (!MacroConfig.get().alertStaffCheck || mc == null || mc.player == null) return;
		if (!PlayerAlertPolicy.isStaffCheck(text)) return;
		boolean allowed = cooldowns.tryAcquire(AlertCooldowns.Kind.STAFF_CHECK, MacroClock.nowMs());
		MacroLogger.get().log("ALERT_STAFF_CHECK source=" + source + (allowed ? "" : " (repeat)") + " text=" + text);
		if (!allowed) return;
		raise("STAFF CHECK", text, true, true);
	}

	/** Main thread, a server container screen is about to open (before it stops the macros). */
	public void onServerOpenScreen(Minecraft mc, String title) {
		if (mc == null || mc.player == null) return;
		if (PlayerAlertPolicy.isStaffCheck(title)) {
			onStaffCheckText(mc, "screen", title);
			return;
		}
		if (!MacroConfig.get().alertStaffCheck || !macroRunning.getAsBoolean()) return;
		// The staff check message usually comes first; its terminal then opens with its own title.
		if (!cooldowns.tryAcquire(AlertCooldowns.Kind.STAFF_CHECK, MacroClock.nowMs())) {
			MacroLogger.get().log("ALERT_SERVER_GUI_SKIPPED after staff check title=" + title);
			return;
		}
		MacroLogger.get().log("ALERT_SERVER_GUI title=" + title);
		raise("Server opened a GUI during macro", title.isBlank() ? "(untitled)" : title, true, true);
	}

	// ==================================================================== macro-stopped alert

	/**
	 * Called by the Mining Bot / Route Walker as they stop. Stops you made yourself (toggle key, GUI stop, target change,
	 * opening your inventory / chat / pause menu / this mod's GUI) are skipped; the rest alert a moment later
	 * unless a sticky alert (world change, staff check, server GUI) already explained it.
	 */
	public static void onMacroStopped(Minecraft mc, String macro, String reason, String display) {
		AlertMonitor monitor = instance;
		if (monitor == null || !MacroConfig.get().alertMacroStopped) return;
		boolean own = switch (reason) {
			case "MANUAL_STOP", "GUI_STOP", "TARGET_CHANGED", "CLIENT_STOPPING", "OWNERSHIP_LOST", "COMBAT_ACTIVE", "SILENT" -> true;
			case "GUI_OPENED" -> mc == null || isPlayerScreen(mc.screen);
			default -> false;
		};
		String screen = mc == null || mc.screen == null ? "-" : mc.screen.getClass().getSimpleName();
		if (own) {
			MacroLogger.get().log("ALERT_MACRO_STOPPED_SKIPPED own macro=" + macro + " reason=" + reason + " screen=" + screen);
			return;
		}
		if ("GUI_OPENED".equals(reason)) display += " (" + screen + ")";
		monitor.pendingStop = new PendingStop(macro, reason, display, MacroClock.nowMs());
	}

	/** Screens you open yourself; the mod's own GUI stops the macros before it is set, so mc.screen is still null. */
	private static boolean isPlayerScreen(Screen screen) {
		return screen == null || screen instanceof PauseScreen || screen instanceof ChatScreen
				|| screen instanceof InventoryScreen || screen instanceof CreativeModeInventoryScreen
				|| screen instanceof DragsimMacroScreen;
	}

	private void flushMacroStop() {
		PendingStop stop = pendingStop;
		if (stop == null) return;
		long now = MacroClock.nowMs();
		if (now - stop.atMs() < STOP_SETTLE_MS) return;
		pendingStop = null;
		String detail = "macro=" + stop.macro() + " reason=" + stop.reason();
		if (macroRunning.getAsBoolean()) {
			MacroLogger.get().log("ALERT_MACRO_STOPPED_SKIPPED restarted " + detail);
			return;
		}
		if (lastStickyRaise != Long.MIN_VALUE && lastStickyRaise >= stop.atMs() - STOP_EXPLAINED_MS) {
			MacroLogger.get().log("ALERT_MACRO_STOPPED_SKIPPED explained " + detail + " by=" + lastRaiseTitle);
			return;
		}
		// A plain alert just before (teleport, knockback ...) is likely the cause: name it.
		String body = stop.display();
		if (lastRaise != Long.MIN_VALUE && lastRaise >= stop.atMs() - STOP_EXPLAINED_MS) {
			body += " - after: " + lastRaiseTitle;
		}
		MacroLogger.get().log("ALERT_MACRO_STOPPED " + detail);
		raise(stop.macro() + " stopped", body, true, true);
	}

	private static void raise(String title, String body, boolean urgent) {
		raise(title, body, urgent, false);
	}

	/**
	 * Desktop notification, screen-edge flash and an on-screen toast (only the notification in recording mode).
	 * Sticky (the macro stopped or is about to): the notification stays until dismissed, see DesktopNotifier.
	 */
	private static void raise(String title, String body, boolean urgent, boolean sticky) {
		MacroConfig config = MacroConfig.get();
		long now = MacroClock.nowMs();
		lastRaise = now;
		lastRaiseTitle = title;
		if (sticky) lastStickyRaise = now;
		if (!config.stealthMode || config.stealthDesktopAlerts) DesktopNotifier.notify(TITLE + " - " + title, body, sticky);
		// Recording mode: nothing in the game window.
		if (config.stealthMode) return;
		AlertFlash.trigger(urgent);
		if (config.toastNotifications) MacroToasts.pushAlert(title, body);
	}

	public void test() {
		raise("Test alert", "This is how alerts look", false);
	}
}
