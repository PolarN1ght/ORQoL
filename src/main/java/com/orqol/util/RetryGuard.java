package com.orqol.util;

import java.util.LinkedHashMap;

/**
 * Failure-only state for client-thread callbacks. Four attempts per bad key,
 * then wait for a real change (new key, resource reload or explicit clear).
 * No timers, tasks, or entries for healthy objects.
 */
public final class RetryGuard<K> {
	private static int generation;
	private int epoch = generation;
	private final int capacity;
	private final LinkedHashMap<K, Failure> failures = new LinkedHashMap<>();
	private record Failure(int count, long next) {}

	public RetryGuard(int capacity) {
		this.capacity = capacity;
	}

	public static void onReload() {
		generation++;
	}

	public void clear() {
		failures.clear();
		epoch = generation;
	}

	public boolean empty() {
		if (epoch != generation) clear();
		return failures.isEmpty();
	}

	public boolean blocked(K key) {
		return blocked(key, System.nanoTime());
	}

	boolean blocked(K key, long now) {
		if (empty()) return false;
		Failure failure = failures.get(key);
		return failure != null && (failure.count >= 4 || now - failure.next < 0);
	}

	public void success(K key) {
		if (!empty()) failures.remove(key);
	}

	public boolean fail(K key) {
		return fail(key, System.nanoTime());
	}

	// Returns true for the first report only.
	boolean fail(K key, long now) {
		if (epoch != generation) clear();
		Failure previous = failures.get(key);
		if (previous == null && failures.size() >= capacity) failures.pollFirstEntry();
		int count = previous == null ? 1 : Math.min(4, previous.count + 1);
		long delay = 500_000_000L << ((count - 1) * 2);
		failures.put(key, new Failure(count, now + delay));
		return previous == null;
	}
}
