package com.orqol.gui;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.PackText;
import net.minecraft.network.chat.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Client-owned labels only. Never feed server text, player input or commands to this table. */
public final class MenuText {
	private MenuText() {}

	public static boolean english() { return !OrqolConfig.get().langEnabled; }
	public static String pick(String zh, String en) { return english() ? en : zh; }
	public static String tr(String label) { return english() ? translate(label) : label; }

	/** Already localized. Keep the actual key names and slash commands intact through tooltip rendering. */
	public static List<Component> navigatorTooltip(NavigatorButtons.Slot slot, boolean quickListEnabled) {
		List<Component> lines = new ArrayList<>();
		lines.add(PackText.preserveLabel(Component.literal(tr(slot.title())).withColor(0xFFFFFFFF)));
		for (String detail : slot.details(quickListEnabled)) {
			lines.add(PackText.preserveLabel(Component.literal(tr(detail)).withColor(0xFFA0A0A0)));
		}
		return lines;
	}

	public static Component listingSelectionHint(boolean placing) {
		return PackText.preserveLabel(BeyondNativeText.label(placing ? "点击左格放入物品" : "Shift + 左键选物品"));
	}

	private static final class Table {
		private static final Map<String, String> LABELS = load();

		private static Map<String, String> load() {
			Map<String, String> labels = new HashMap<>();
			var stream = MenuText.class.getResourceAsStream("/assets/orqol/ui_en.tsv");
			if (stream == null) return Map.of();
			try (var lines = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
				String line;
				while ((line = lines.readLine()) != null) {
					int split = line.indexOf('\t');
					if (split > 0) labels.put(line.substring(0, split), line.substring(split + 1));
				}
			} catch (IOException ignored) {
				return Map.of();
			}
			return Map.copyOf(labels);
		}
	}

	static String translate(String label) {
		String found = Table.LABELS.get(label);
		if (found != null) return found;
		if (label.startsWith("翻译成功 · ")) return label.replace("翻译成功", "Success");
		if (label.startsWith("翻译失败 · HTTP ")) return label.replace("翻译失败", "Failed");
		if (label.startsWith("测试译文")) return label.replace("测试译文", "Test result");
		if (label.startsWith("第 ") && label.endsWith(" 页")) return "Page " + label.substring(2, label.length() - 2);
		if (label.startsWith("已复制群号 ")) return "QQ group copied " + label.substring(6);
		if (label.startsWith("服务器地址无效：")) return "Invalid address " + label.substring(8);
		if (label.startsWith("数量 × ")) return label.replace("数量", "Qty").replace("点击左格取回", "Click to remove");
		int space = label.lastIndexOf(' ');
		if (space > 0 && Character.isDigit(label.charAt(0))) {
			String number = label.substring(0, space);
			return switch (label.substring(space + 1)) {
				case "秒" -> number + " s";
				case "区块" -> number + " Chunks";
				case "帧/秒" -> number + " fps";
				case "刻" -> number + " ticks";
				case "像素" -> number + "px";
				default -> label;
			};
		}
		return label;
	}
}
