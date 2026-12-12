package com.orqol.chat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.TextAlignment;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 右键聊天栏找人名：借助 ChatComponent#captureClickableText 拿到聊天文字，
 * 取出说话者名字，用于“固定私聊”。
 *
 * <p>captureClickableText 的鼠标参数必须是屏幕坐标（它按鼠标位置决定滚动量），
 * 返回的文字盒子是聊天区坐标系，这里用“最下面一行贴着聊天底边”推算整体偏移。
 */
public final class ChatClickProbe implements ActiveTextCollector {
	private static final Pattern NAME = Pattern.compile("([A-Za-z0-9_]{3,16})\\s*(?::|→|->)");
	private static final Parameters DEFAULT = new Parameters(new org.joml.Matrix3x2f());
	private static long lastProbeLog;

	private final List<Hit> hits = new ArrayList<>();

	public record Hit(int x, int y, int w, int h, FormattedCharSequence seq) {
	}

	public List<Hit> hits() {
		return hits;
	}

	@Override
	public Parameters defaultParameters() {
		return DEFAULT;
	}

	@Override
	public void defaultParameters(Parameters parameters) {
	}

	@Override
	public void accept(TextAlignment alignment, int x, int y, Parameters parameters, FormattedCharSequence seq) {
		Minecraft client = Minecraft.getInstance();
		int width = client == null || client.font == null ? 0 : client.font.width(seq);
		hits.add(new Hit(x, y, width, 9, seq));
	}

	@Override
	public void acceptScrolling(Component text, int x, int y, int width, int height, int scrollOffset,
			Parameters parameters) {
	}

	private static int offsetY(ChatClickProbe probe, Minecraft client) {
		int maxY = Integer.MIN_VALUE;
		for (Hit hit : probe.hits()) {
			maxY = Math.max(maxY, hit.y() + hit.h());
		}
		if (maxY == Integer.MIN_VALUE) {
			return 0;
		}
		return (client.getWindow().getGuiScaledHeight() - 40) - maxY;
	}

	/** 鼠标位置的说话者名字；找不到返回 null。 */
	public static String nameAt(ChatComponent chat, double mouseX, double mouseY) {
		if (chat == null) {
			return null;
		}
		try {
			Minecraft client = Minecraft.getInstance();
			if (client == null || client.font == null) {
				return null;
			}
			ChatClickProbe probe = new ChatClickProbe();
			chat.captureClickableText(probe, (int) mouseX, (int) mouseY, ChatComponent.DisplayMode.FOREGROUND);
			int off = offsetY(probe, client);
			for (Hit hit : probe.hits()) {
				int screenY = hit.y() + off;
				if (mouseX < hit.x() || mouseX >= hit.x() + hit.w()
						|| mouseY < screenY || mouseY >= screenY + hit.h()) {
					continue;
				}
				String name = extractName(plain(hit.seq()));
				if (name != null) {
					return name;
				}
			}
		} catch (Throwable ignored) {
		}
		return null;
	}

	/** 当前聊天里能识别出的说话者（从下往上，最多 8 个）。 */
	public static List<String> visibleNames(ChatComponent chat) {
		List<String> out = new ArrayList<>();
		if (chat == null) {
			return out;
		}
		try {
			Minecraft client = Minecraft.getInstance();
			if (client == null) {
				return out;
			}
			ChatClickProbe probe = new ChatClickProbe();
			chat.captureClickableText(probe, 100, client.getWindow().getGuiScaledHeight() - 60,
				ChatComponent.DisplayMode.FOREGROUND);
			List<Hit> hits = probe.hits();
			java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
			for (int i = hits.size() - 1; i >= 0 && seen.size() < 20; i--) {
				String text = plain(hits.get(i).seq());
				String name = extractName(text);
				if (name == null) {
					String trimmed = text == null ? "" : text.trim();
					// 名字常常单独成一段，后面一段以冒号/箭头开头
					if (trimmed.matches("[A-Za-z0-9_]{3,16}") && i + 1 < hits.size()) {
						String next = plain(hits.get(i + 1).seq()).trim();
						if (next.startsWith(":") || next.startsWith("：")
								|| next.startsWith("→") || next.startsWith("->")) {
							name = trimmed;
						}
					}
				}
				if (name != null) {
					seen.add(name);
				}
			}
			out.addAll(seen);
		} catch (Throwable ignored) {
		}
		return out;
	}


	private static String plain(FormattedCharSequence seq) {
		StringBuilder sb = new StringBuilder();
		seq.accept((index, style, cp) -> {
			sb.appendCodePoint(cp);
			return true;
		});
		return sb.toString();
	}

	private static String extractName(String text) {
		if (text == null || text.isBlank()) {
			return null;
		}
		Matcher m = NAME.matcher(text);
		if (m.find()) {
			return m.group(1);
		}
		return null;
	}
}
