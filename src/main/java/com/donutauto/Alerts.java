package com.donutauto;

import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/** Log file, chat messages and the optional Discord webhook. */
public final class Alerts {
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
	private static final Gson GSON = new Gson();
	private static final HttpClient HTTP = HttpClient.newHttpClient();
	private static Path logFile;

	private Alerts() {}

	public static void init() {
		logFile = FabricLoader.getInstance().getConfigDir().resolve("donutauto.log");
	}

	/** Log file only. */
	public static void info(String text) {
		write("INFO", text);
	}

	/** Log file + chat + Discord (if set). For anything the owner should know about. */
	public static void notifyUser(String text) {
		write("ALERT", text);
		chat(text);
		sendDiscord(text);
	}

	public static void notifyLocal(String text) {
		info(text);
		chat(text);
	}

	private static void chat(String text) {
		MinecraftClient c = MinecraftClient.getInstance();
		if (c != null && c.player != null) {
			c.player.sendMessage(Text.literal("[DonutAuto] " + text), false);
		}
	}

	private static void write(String level, String text) {
		if (logFile == null) return;
		String line = LocalDateTime.now().format(TIME) + " [" + level + "] " + text + System.lineSeparator();
		try {
			Files.writeString(logFile, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException ignored) {
			// logging must never crash the game
		}
	}

	private static void sendDiscord(String text) {
		String url = Config.get().discordWebhook;
		if (url == null || url.isBlank()) return;
		try {
			String body = GSON.toJson(Map.of("content", "[DonutAuto] " + text));
			HttpRequest req = HttpRequest.newBuilder(URI.create(url))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body))
				.build();
			HTTP.sendAsync(req, HttpResponse.BodyHandlers.discarding()).exceptionally(e -> null);
		} catch (Exception ignored) {
			// bad URL etc.
		}
	}
}
