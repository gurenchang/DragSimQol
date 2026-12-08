package com.dragsim.macro.client.alert;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Shared delayed entity-spawn queue used by {@link AlertMonitor} and {@link SpawnLogCommand}.
 * Name and held/displayed item arrive in the entity-data packet right after the spawn packet, so
 * newly loaded entities are held for a couple of client ticks before being described.
 */
final class EntitySpawnBuffer {
	static final int DEFAULT_DELAY_TICKS = 2;

	record Entry(Entity entity, Vec3 spawnPos, double distance, double dy, long dueTick) {
	}

	private final int delayTicks;
	private final List<Entry> pending = new ArrayList<>();
	private long ticks;

	EntitySpawnBuffer() {
		this(DEFAULT_DELAY_TICKS);
	}

	EntitySpawnBuffer(int delayTicks) {
		this.delayTicks = Math.max(0, delayTicks);
	}

	/** Horizontal (XZ) distance between two entities so entities dropped from above still count. */
	static double horizontalDistance(Entity from, Entity to) {
		double dx = to.getX() - from.getX();
		double dz = to.getZ() - from.getZ();
		return Math.sqrt(dx * dx + dz * dz);
	}

	/** Enqueues {@code entity} if within {@code maxHorizontalRadius} of {@code player}; returns {@code true} if queued. */
	boolean enqueueIfWithin(Entity player, Entity entity, double maxHorizontalRadius) {
		double distance = horizontalDistance(player, entity);
		if (distance > maxHorizontalRadius) return false;
		add(entity, entity.position(), distance, entity.getY() - player.getY());
		return true;
	}

	void add(Entity entity, Vec3 spawnPos, double distance, double dy) {
		pending.add(new Entry(entity, spawnPos, distance, dy, ticks + delayTicks));
	}

	boolean isEmpty() {
		return pending.isEmpty();
	}

	void clear() {
		pending.clear();
	}

	/** Advances by one client tick and drains every entry whose delay has elapsed, in insertion order. */
	List<Entry> tickAndDrain() {
		ticks++;
		if (pending.isEmpty()) return List.of();
		List<Entry> due = new ArrayList<>();
		pending.removeIf(p -> {
			if (p.dueTick() > ticks) return false;
			due.add(p);
			return true;
		});
		return due;
	}
}
