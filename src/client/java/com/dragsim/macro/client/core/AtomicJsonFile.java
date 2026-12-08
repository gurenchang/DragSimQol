package com.dragsim.macro.client.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Shared atomic JSON file I/O utility.
 * Writes to a sibling {@code .tmp} file first, atomically replaces the target
 * (falling back to {@link StandardCopyOption#REPLACE_EXISTING} when the filesystem
 * does not support atomic rename), and cleans up any leftover {@code .tmp} file on failure.
 */
public final class AtomicJsonFile {
	public static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private AtomicJsonFile() {
	}

	/** Atomically writes UTF-8 text to {@code target}. */
	public static void writeString(Path target, String content) throws IOException {
		Path parent = target.getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}
		Path tmp = target.resolveSibling(target.getFileName().toString() + ".tmp");
		boolean moved = false;
		try {
			Files.writeString(tmp, content, StandardCharsets.UTF_8);
			try {
				Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
			}
			moved = true;
		} finally {
			if (!moved) {
				try {
					Files.deleteIfExists(tmp);
				} catch (IOException ignored) {
				}
			}
		}
	}

	/** Serializes {@code value} with the shared pretty {@link Gson} and writes atomically. */
	public static void writeJson(Path target, Object value) throws IOException {
		writeString(target, GSON.toJson(value));
	}
}
