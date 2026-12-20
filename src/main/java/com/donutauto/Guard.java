package com.donutauto;

/**
 * Timer + retry counter for one step of a task.
 * Usage: guard.reset() when a step starts; every tick call guard.timedOut();
 * on a timeout call guard.retry() and redo the step, or stop the task when it returns false.
 */
public final class Guard {
	private final int timeoutTicks;
	private final int maxRetries;
	private int ticks;
	private int retries;

	public Guard(int timeoutTicks, int maxRetries) {
		this.timeoutTicks = timeoutTicks;
		this.maxRetries = maxRetries;
	}

	/** Start of a new step: timer and retries both restart. */
	public void reset() {
		ticks = 0;
		retries = 0;
	}

	/** Call once per tick. True when this attempt has run out of time. */
	public boolean timedOut() {
		return ++ticks > timeoutTicks;
	}

	/** Register a failed attempt. False when there are no tries left. */
	public boolean retry() {
		ticks = 0;
		return ++retries <= maxRetries;
	}

	public int retries() {
		return retries;
	}
}
