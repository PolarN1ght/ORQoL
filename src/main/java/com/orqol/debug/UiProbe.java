package com.orqol.debug;

import com.orqol.config.OrqolConfig;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;

/**
 * 容器标题/侧栏说明框的取证探针（默认关闭，{@code config/orqol.json} 里 {@code uiProbe = true} 才开工）。
 *
 * <p>为什么需要它：OR 的商店/图鉴界面把说明框用位图字体的瓦片拼出来（{@code menus/note}、
 * {@code menus/hud}），中文要按原坐标重绘就必须先知道真实字体路径、码位序列和行结构。
 * 这些只有进游戏才能看到，所以先落一份可读的转储，再据此实现排版，避免凭猜改像素。
 *
 * <p>输出：{@code config/orqol-ui.txt}，每种签名只写一次，上限 200 行。
 */
public final class UiProbe {
	private static final Set<String> SEEN = new HashSet<>();
	/** 同一组件每帧都会被提交：按身份先挡一次，避免每帧拼签名。 */
	private static final java.util.Map<Component, Boolean> SEEN_IDENTITY = new java.util.IdentityHashMap<>();
	private static final int MAX_IDENTITY = 512;
	private static int lines;
	private static final int LIMIT = 2000;

	private UiProbe() {
	}

	public static void dump(String kind, Component component) {
		OrqolConfig config = OrqolConfig.get();
		if (config == null || !config.uiProbe || component == null || lines >= LIMIT) {
			return;
		}
		if (SEEN_IDENTITY.put(component, Boolean.TRUE) != null) {
			return;
		}
		if (SEEN_IDENTITY.size() > MAX_IDENTITY) {
			SEEN_IDENTITY.clear();
		}
		try {
			StringBuilder signature = new StringBuilder(160);
			signature.append(kind).append(" text=\"").append(component.getString()).append('"');
			component.visit((style, content) -> {
				FontDescription font = style == null ? null : style.getFont();
				String color = style == null || style.getColor() == null
					? "inherit"
					: String.format("#%06X", style.getColor().getValue());
				signature.append(" | ").append(font == null ? "default" : font.toString())
					.append('[').append(color).append("]:");
				for (int i = 0; i < content.length(); ) {
					int cp = content.codePointAt(i);
					signature.append(String.format("U+%04X", cp));
					i += Character.charCount(cp);
				}
				return java.util.Optional.empty();
			}, net.minecraft.network.chat.Style.EMPTY);
			String line = signature.toString();
			if (!SEEN.add(line)) {
				return;
			}
			if (lines == 0) {
				Files.writeString(path(), "", StandardCharsets.UTF_8);
			}
			Files.writeString(path(), line + System.lineSeparator(), StandardCharsets.UTF_8,
				java.nio.file.StandardOpenOption.APPEND);
			lines++;
		} catch (Throwable ignored) {
			lines = LIMIT + 1;
		}
	}

	private static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("orqol-ui.txt");
	}
}
