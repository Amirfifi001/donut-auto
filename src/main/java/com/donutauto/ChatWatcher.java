package com.donutauto;

import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.MinecraftClient;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Keeps the recent server messages. Tasks use it to learn what happened
 * ("too many listed items", "you bought ..."): chat is the most reliable signal the server gives.
 */
public class ChatWatcher {
	private static final int MAX = 300;
	private final Deque<String> recent = new ArrayDeque<>();
	private final Deque<String> unread = new ArrayDeque<>();

	public void init() {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (!overlay) onMessage(message.getString());
		});
	}

	/** First unread message that matches (and removes it), or null. Tasks call this every tick. */
	public String poll(Pattern pattern) {
		Iterator<String> it = unread.iterator();
		while (it.hasNext()) {
			String s = it.next();
			if (pattern.matcher(s).find()) {
				it.remove();
				return s;
			}
		}
		return null;
	}

	/** Forget everything not read yet. Call right before an action whose answer you wait for. */
	public void clearUnread() {
		unread.clear();
	}

	public List<String> last(int n) {
		List<String> all = new ArrayList<>(recent);
		return all.subList(Math.max(0, all.size() - n), all.size());
	}

	private void onMessage(String text) {
		recent.addLast(text);
		while (recent.size() > MAX) recent.removeFirst();
		unread.addLast(text);
		while (unread.size() > MAX) unread.removeFirst();

		Config cfg = Config.get();
		if (cfg.logChat) Alerts.info("chat: " + text);
		if (DonutAutoClient.GUIWATCH.armed() > 0) Gui.note("chat: " + text);

		MinecraftClient client = MinecraftClient.getInstance();
		List<String> words = new ArrayList<>(cfg.alertWords);
		if (cfg.alertOnOwnName && client.player != null) {
			words.add(client.player.getName().getString());
		}
		String lower = text.toLowerCase();
		for (String w : words) {
			if (w == null || w.isBlank()) continue;
			if (lower.contains(w.toLowerCase())) {
				Alerts.notifyUser("chat mentions \"" + w + "\": " + shorten(text));
				if (cfg.stopOnAlertWord) {
					DonutAutoClient.TASKS.stop(client, "chat alert word: " + w);
				}
				break;
			}
		}
	}

	private static String shorten(String s) {
		return s.length() <= 120 ? s : s.substring(0, 117) + "...";
	}
}
