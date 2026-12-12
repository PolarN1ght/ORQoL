package com.orqol;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 极轻量计数器：只在开关打开时累加，用来定位「哪个渲染钩子每秒被调用几万次」这类问题。
 *
 * <p>禁用时只是一次 volatile 读取，不产生可测开销。
 *
 * <p><b>槽位（5.9.7）</b>：调用量最大的两个接缝（itemdisplay.extract / finish.submit）每秒十万次，
 * 用字符串键的 map 查找本身就有几十纳秒，会污染测量结果。这类热点改用 {@link Hook} 对象：
 * 名字只在报告时用，热路径上是两个 AtomicLong 直加。
 */
public final class Prof {
	private static volatile boolean enabled;
	private static final Map<String, AtomicLong> COUNTERS = new ConcurrentHashMap<>();
	private static final Map<String, AtomicLong> NANOS = new ConcurrentHashMap<>();
	/** 槽位形式的统计（按名字登记，热路径不查 map）。 */
	private static final List<Hook> HOOKS = new ArrayList<>();
	private static volatile long windowStart = System.currentTimeMillis();

	private Prof() {
	}

	public static boolean enabled() {
		return enabled;
	}

	public static void toggle() {
		enabled = !enabled;
		COUNTERS.clear();
		windowStart = System.currentTimeMillis();
	}

	/**
	 * 登记一个槽位统计。**必须在类初始化时调用一次**（静态 final 字段），不要放进热路径。
	 */
	public static Hook hook(String name) {
		Hook hook = new Hook(name);
		HOOKS.add(hook);
		return hook;
	}

	public static void count(String key) {
		if (!enabled) {
			return;
		}
		// 热路径每秒调用十万次：先 get 命中（不分配 lambda、不建捕获），只有第一次才走 computeIfAbsent。
		AtomicLong box = COUNTERS.get(key);
		if (box == null) {
			box = COUNTERS.computeIfAbsent(key, k -> new AtomicLong());
		}
		box.incrementAndGet();
	}

	public static void time(String key, long nanos) {
		if (!enabled) {
			return;
		}
		AtomicLong box = NANOS.get(key);
		if (box == null) {
			box = NANOS.computeIfAbsent(key, k -> new AtomicLong());
		}
		box.addAndGet(nanos);
	}

	public static long begin() {
		return enabled ? System.nanoTime() : 0L;
	}

	/** 高频接缝用的槽位统计：名字只用于报告，热路径不查 map。 */
	public static final class Hook {
		private final String name;
		private final AtomicLong nanos = new AtomicLong();
		private final AtomicLong calls = new AtomicLong();

		private Hook(String name) {
			this.name = name;
		}

		public long begin() {
			return enabled ? System.nanoTime() : 0L;
		}

		/** @param t0 {@link #begin()} 的返回值；关闭时是 0，直接返回。 */
		public void end(long t0) {
			if (t0 == 0L) {
				return;
			}
			nanos.addAndGet(System.nanoTime() - t0);
			calls.incrementAndGet();
		}
	}

	/** 每 5 秒输出一次计数，返回是否输出。 */
	public static void tickReport() {
		if (!enabled) {
			return;
		}
		long now = System.currentTimeMillis();
		long elapsed = now - windowStart;
		if (elapsed < 5000L) {
			return;
		}
		windowStart = now;
		StringBuilder out = new StringBuilder("[ORQoL] 性能计数（每 " + elapsed + "ms）：");
		HOOKS.sort((a, b) -> Long.compare(b.nanos.get(), a.nanos.get()));
		int shown = 0;
		for (Hook hook : HOOKS) {
			long ms = hook.nanos.getAndSet(0) / 1_000_000L;
			if (shown++ >= 6) {
				hook.calls.getAndSet(0);
				continue;
			}
			out.append(" [").append(hook.name).append(' ').append(ms).append("ms]");
		}
		NANOS.entrySet().stream()
			.sorted((a, b) -> Long.compare(b.getValue().get(), a.getValue().get()))
			.limit(6)
			.forEach(e -> out.append(" [").append(e.getKey()).append(" ")
				.append(e.getValue().getAndSet(0) / 1_000_000L).append("ms]"));
		int counted = 0;
		for (Hook hook : HOOKS) {
			long calls = hook.calls.getAndSet(0);
			if (counted++ >= 8) {
				continue;
			}
			out.append(' ').append(hook.name).append('=').append(calls);
		}
		COUNTERS.entrySet().stream()
			.sorted((a, b) -> Long.compare(b.getValue().get(), a.getValue().get()))
			.limit(8)
			.forEach(e -> out.append(" ").append(e.getKey()).append("=").append(e.getValue().getAndSet(0)));
		OrQol.LOGGER.info(out.toString());
	}
}
