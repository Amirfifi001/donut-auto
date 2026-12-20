package com.donutauto;

import net.minecraft.client.MinecraftClient;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/** Runs the queued tasks one after another and stops everything if no progress is made. */
public class TaskManager {
	private final Deque<Task> queue = new ArrayDeque<>();
	private Task current;
	private boolean running;
	private boolean paused;
	private boolean halted;
	private long lastProgressMs;

	public boolean isRunning() {
		return running;
	}

	public String describe() {
		if (halted) return "emergency stop; use /donutauto resume";
		if (!running) return "stopped";
		return (paused ? "waiting" : "running") + ", task: " + (current == null ? "-" : current.name())
			+ ", queued: " + queue.size();
	}

	public boolean currentOwnsScreens() {
		return running && current != null && current.ownsScreens();
	}

	public boolean isHalted() {
		return halted;
	}

	public void halt(MinecraftClient client) {
		halted = true;
		stop(client, "emergency stop");
	}

	public boolean unlock() {
		boolean wasHalted = halted;
		halted = false;
		return wasHalted;
	}

	public void markProgress() {
		lastProgressMs = System.currentTimeMillis();
	}

	/** Default start: the normal work cycle (for now only the test task). */
	public boolean start(MinecraftClient client) {
		List<String> jobs = Config.get().jobs;
		if (jobs.isEmpty()) return startWith(client, new HeartbeatTask());
		Jobs.Result r = Jobs.parse(jobs);
		if (r.error() != null) {
			Alerts.notifyLocal("jobs not started: " + r.error());
			return false;
		}
		return startWith(client, r.tasks().toArray(new Task[0]));
	}

	/** Start with exactly these tasks, in this order. */
	public boolean startWith(MinecraftClient client, Task... tasks) {
		if (halted || running || client.player == null || client.world == null) return false;
		queue.clear();
		current = null;
		queue.addAll(Arrays.asList(tasks));
		running = true;
		paused = false;
		markProgress();
		Alerts.notifyUser("started");
		return true;
	}

	public void stop(MinecraftClient client, String reason) {
		boolean wasRunning = running;
		running = false;
		paused = false;
		if (current != null) {
			try {
				current.onStop(client);
			} catch (Exception ignored) {
				// keep stopping
			}
		}
		current = null;
		queue.clear();
		if (wasRunning) Alerts.notifyUser("stopped: " + reason);
	}

	/** @param ready false while joining, going home, eating, lagging or on a break: tasks wait and the stuck timer does not run */
	public void tick(MinecraftClient client, boolean ready) {
		if (!running) return;
		if (!ready) {
			if (!paused && current != null) {
				try {
					current.onPause(client);
				} catch (Exception e) {
					stop(client, "could not pause the task safely");
					return;
				}
			}
			paused = true;
			markProgress();
			return;
		}
		paused = false;

		if (current == null) {
			current = queue.poll();
			if (current == null) {
				stop(client, "no more tasks");
				return;
			}
			Alerts.info("task started: " + current.name());
			markProgress();
		}

		Task task = current;
		boolean done;
		try {
			done = task.tick(client);
		} catch (Exception e) {
			Alerts.notifyUser("task " + task.name() + " crashed: " + e);
			stop(client, "task crashed");
			return;
		}
		if (!running) return; // the task stopped everything itself

		if (done) {
			Alerts.info("task finished: " + task.name());
			current = null;
			markProgress();
			return;
		}

		int limit = Config.get().stuckSeconds;
		if (System.currentTimeMillis() - lastProgressMs > limit * 1000L) {
			stop(client, "no progress for " + limit + " seconds");
		}
	}
}
