package com.orqol.gui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** 主菜单和加载流程共用一组随机排序的官网海报。页面重建、窗口缩放不重置计时。 */
final class RealmsPosters {
	static final List<String> PATHS = List.of(
		"isles_encore", "posters/mini-mayhem", "posters/goals-and-gills",
		"posters/oceans-of-abundance", "posters/fiery-frontier", "posters/year-of-the-dragon",
		"posters/fearful-festival", "posters/blight-and-fight", "posters/parties-and-petals",
		"posters/joy-and-toys", "posters/the-savanna", "posters/beta-announcement"
	);
	static final int INTERVAL_MS = 15_000;
	static final int FADE_MS = 1_000;
	private final Random random;
	private final List<Integer> order = new ArrayList<>();
	private int cursor;
	private int current;
	private int next;
	private int alpha;
	private boolean loading;
	private long started = -1;
	private long lastDraw;

	RealmsPosters(Random random) {
		this.random = random;
		for (int i = 0; i < PATHS.size(); i++) order.add(i);
		Collections.shuffle(order, random);
		current = order.get(0);
		next = order.get(1);
		cursor = 2;
	}

	void update(long now, boolean loading) {
		if (started == -1) {
			started = now;
		} else if (loading != this.loading || now - started >= INTERVAL_MS
				|| (loading && now - lastDraw > 5_000)) {
			// 连续的进服、重配、下载地形保持一张。回到游戏一段时间后再次传送则换图。
			current = next;
			if (cursor == order.size()) {
				Collections.shuffle(order, random);
				if (order.get(0) == current) Collections.swap(order, 0, 1);
				cursor = 0;
			}
			next = order.get(cursor++);
			started = now;
		}
		this.loading = loading;
		lastDraw = now;
		long fade = now - started - (INTERVAL_MS - FADE_MS);
		float t = Math.max(0, fade) / (float) FADE_MS;
		alpha = Math.round(255 * t * t * (3 - 2 * t));
	}

	int current() { return current; }
	int next() { return next; }
	int alpha() { return alpha; }
}
