package com.orqol.mixin;

import com.linguafranca.Channel;
import com.linguafranca.TextTranslator;
import com.orqol.lang.Lang;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Translates item names and tooltips (the server puts most of its visible text here). */
@Mixin(ItemStack.class)
public abstract class ItemStackTranslateMixin {
	private static long orqol$lastSongLog;
	@Inject(method = "getHoverName", at = @At("RETURN"), cancellable = true)
	private void orqol$hoverName(CallbackInfoReturnable<Component> cir) {
		// 附魔台货架上的候选附魔书：名字保持服务器原样（服务器用装饰字体画），不能在这里
		// 就翻成中文——tooltip 的第一行也是取这个显示名，翻了以后看到的书和买到的不一致。
		if (Lang.isEnchantCandidateStack((ItemStack) (Object) this)) {
			return;
		}
		if (orqol$isPlayerProfile((ItemStack) (Object) this)) {
			// 玩家头颅的显示名就是玩家名；名字绝不能翻译。
			return;
		}
		Component original = cir.getReturnValue();
		if (original == null) {
			return;
		}
		String rawName = original.getString();
		if (Lang.isFinishTokenName(rawName)) {
			String canonical = Lang.canonicalFinishTokenName(rawName);
			if (canonical != null) {
				cir.setReturnValue(Component.literal(canonical).withStyle(original.getStyle()));
				return;
			}
		}
		Component translated = TextTranslator.withChannel(Channel.ITEM_NAME,
			() -> Lang.translate(original));
		if (translated != original) {
			// 名字的金色/加粗常写在根组件上，重建后要显式接回来。
			translated = translated.copy().withStyle(original.getStyle());
			cir.setReturnValue(translated);
		}
	}

	private static boolean orqol$isPlayerProfile(ItemStack stack) {
		try {
			return stack != null && stack.get(DataComponents.PROFILE) != null;
		} catch (Throwable ignored) {
			return false;
		}
	}

	/** 取第 i 行去掉格式后的文本；越界返回 null。 */
	private static String orqol$lineText(List<Component> lines, int index) {
		if (index < 0 || index >= lines.size()) {
			return null;
		}
		Component c = lines.get(index);
		String t = c == null ? "" : net.minecraft.ChatFormatting.stripFormatting(c.getString());
		return t == null ? null : t.trim();
	}

	/** 字母字符个数，用来识别纯图标行。 */
	private static int orqol$letters(String text) {
		int n = 0;
		for (int i = 0; i < text.length(); i++) {
			if (Character.isLetter(text.charAt(i))) {
				n++;
			}
		}
		return n;
	}
	/** 内容判定：首行是乐谱/歌集名，且存在 PAINTABLE 徽章，才按乐谱处理（不依赖物品注册 id）。 */
	private static boolean orqol$looksLikeMusicTooltip(List<Component> lines) {
		if (lines == null || lines.isEmpty()) {
			return false;
		}
		Component first = lines.get(0);
		String head = first == null ? "" : net.minecraft.ChatFormatting.stripFormatting(first.getString());
		if (head == null) {
			return false;
		}
		head = head.trim().toLowerCase(java.util.Locale.ROOT);
		boolean musicName = head.equals("music sheet") || head.equals("blank music sheet")
			|| head.contains("music sheet") || head.contains("song book") || head.contains("songbook")
			|| head.contains("乐谱") || head.contains("歌集") || head.contains("歌本");
		if (!musicName) {
			return false;
		}
		for (Component c : lines) {
			String t = c == null ? "" : net.minecraft.ChatFormatting.stripFormatting(c.getString());
			if (t != null && t.contains("PAINTABLE")) {
				return true;
			}
		}
		return false;
	}
	@Inject(method = "getTooltipLines", at = @At("RETURN"), cancellable = true)
	private void orqol$tooltipLines(Item.TooltipContext context, Player player, TooltipFlag flag,
			CallbackInfoReturnable<List<Component>> cir) {
		// 乐谱 / 歌本：只把“歌名 + 作者”那几行登记为保持原文；标题、价格、点击提示照常翻译。
		try {
			// 用内容判定（首行是乐谱/歌集名 + 存在 PAINTABLE 徽章），不依赖物品注册 id。
			List<Component> tipLines = cir.getReturnValue();
			if (tipLines != null) {
				ItemStack stack = (ItemStack) (Object) this;
				if (orqol$isPlayerProfile(stack)) {
					String title = orqol$lineText(tipLines, 0);
					if (title != null && !title.isBlank()) {
						Lang.suppressDrawn(title, 600_000L);
					}
				}
			}
			if (tipLines != null && orqol$looksLikeMusicTooltip(tipLines)) {
				{
					int badge = -1;
					for (int i = 0; i < tipLines.size(); i++) {
						Component c = tipLines.get(i);
						String t = c == null ? "" : net.minecraft.ChatFormatting.stripFormatting(c.getString());
						if (t != null && t.contains("PAINTABLE")) {
							badge = i;
							break;
						}
					}
					if (badge >= 0) {
						java.util.List<String> keep = new java.util.ArrayList<>();
						// 先看有没有“1. 曲名”这样的曲目行：有则是歌本，只保护曲目行及其折行续行。
						boolean numbered = false;
						for (int i = badge + 1; i < tipLines.size(); i++) {
							String t = orqol$lineText(tipLines, i);
							if (t != null && t.matches("^\\d+\\..*")) {
								numbered = true;
								break;
							}
						}
						if (numbered) {
							boolean inSong = false;
							for (int i = badge + 1; i < tipLines.size(); i++) {
								String t = orqol$lineText(tipLines, i);
								if (t == null || t.isEmpty() || orqol$letters(t) == 0) {
									inSong = false;
									if (t != null && t.isEmpty()) {
										continue;
									}
									continue;
								}
								if (t.matches("^\\d+\\..*")) {
									inSong = true;
									keep.add(t);
									continue;
								}
								if (inSong) {
									keep.add(t);   // 曲名折行/作者续行
								}
							}
						} else {
							// 单张乐谱：徽章后的曲名与作者（最多 3 行），遇图标/空行/价格提示即停。
							for (int i = badge + 1; i < tipLines.size() && keep.size() < 3; i++) {
								String t = orqol$lineText(tipLines, i);
								if (t == null || t.isEmpty()) {
									break;
								}
								String lower = t.toLowerCase(java.util.Locale.ROOT);
								if (lower.contains("price") || lower.contains("seller") || lower.contains("time left")
										|| lower.contains("click") || lower.contains("价格") || lower.contains("卖家")
										|| lower.contains("剩余时间") || lower.contains("点击")) {
									break;
								}
								if (orqol$letters(t) == 0) {
									break;
								}
								keep.add(t);
							}
						}
						if (!keep.isEmpty()) {
							long nowLog = System.currentTimeMillis();
							if (nowLog - orqol$lastSongLog > 2000L) {
								orqol$lastSongLog = nowLog;
								com.orqol.OrQol.LOGGER.info("[ORQoL][song] 登记保持原文 {} 行: {}", keep.size(), keep);
							}
						}
						Lang.suppressSongLines(keep);
					}
				}
			}
		} catch (Throwable ignored) {
		}

		// 歌集：把 “1. 曲名 2. 曲名” 拆成独立行（仅歌集，乐谱不受影响）。
		try {
			List<Component> tip = cir.getReturnValue();
			// C 方案：LF 之前按服务器样式登记作者段原文（不改文本，只用于跳过翻译）。
			try {
				if (tip != null && !tip.isEmpty()) {
					boolean music = false;
					for (Component probe : tip) {
						String s = probe == null ? "" : probe.getString().trim().toLowerCase(java.util.Locale.ROOT);
						if (s.contains("music sheet") || s.contains("song book") || s.contains("songbook")
								|| s.equals("乐谱") || s.equals("歌集") || s.equals("歌本")) {
							music = true;
							break;
						}
					}
					if (music) {
						net.minecraft.network.chat.Style titleStyle = null;
						java.util.List<String> authors = new java.util.ArrayList<>();
						for (Component line : tip) {
							if (line == null) {
								continue;
							}
							java.util.List<net.minecraft.network.chat.Style> rs = new java.util.ArrayList<>();
							java.util.List<String> tx = new java.util.ArrayList<>();
							line.visit((st, s2) -> { rs.add(st); tx.add(s2); return java.util.Optional.empty(); },
									net.minecraft.network.chat.Style.EMPTY);
							if (titleStyle == null) {
								if (!rs.isEmpty()) {
									titleStyle = rs.get(0);
								}
								continue;
							}
							for (int r = 0; r < tx.size(); r++) {
								if (rs.get(r).getColor() != null && titleStyle.getColor() != null
										&& !rs.get(r).getColor().equals(titleStyle.getColor())) {
									authors.add(tx.get(r));
								}
							}
						}
						com.linguafranca.TextTranslator.noteTooltipAuthors(authors);
					}
				}
			} catch (Throwable ignored) {
			}
			if (tip != null && !tip.isEmpty()) {
				String head = tip.get(0) == null ? "" : net.minecraft.ChatFormatting.stripFormatting(tip.get(0).getString());
				String lowerHead = head == null ? "" : head.trim().toLowerCase(java.util.Locale.ROOT);
				boolean songbook = lowerHead.contains("歌集") || lowerHead.contains("song book") || lowerHead.contains("songbook");
				if (songbook) {
					com.linguafranca.TextTranslator.markSongbook();
					List<Component> rebuilt = new java.util.ArrayList<>();
					for (Component line : tip) {
						String txt = line == null ? "" : net.minecraft.ChatFormatting.stripFormatting(line.getString());
						if (txt == null || !txt.matches(".*\\s\\d+\\.\\s.*")) {
							rebuilt.add(line);
							continue;
						}
						for (String part : txt.split("(?=\\s\\d+\\.\\s)")) {
							if (part.isBlank()) {
								continue;
							}
						String trimmedPart = part.trim();
						rebuilt.add(net.minecraft.network.chat.Component.literal(trimmedPart).withStyle(line.getStyle()));
						com.linguafranca.TextTranslator.noteSongTitles(java.util.List.of(trimmedPart, trimmedPart.replaceFirst("^\\d+\\.\\s*", "").trim()));
						}
					}
					cir.setReturnValue(rebuilt);
				}
			}
		} catch (Throwable ignored) {
		}
		// LF 只在 ClientTooltipComponent 的 FCS 接缝翻译 tooltip；**没有**列表级翻译。
		// 列表级翻译会改变行数与行宽、破坏世界面板排版，因此这里保持原样。
		if (true) {
			return;
		}
		List<Component> lines = cir.getReturnValue();
		if (lines == null || lines.isEmpty()) {
			return;
		}
		// Per line translation alone would leave the sentences the server wrapped over several lines
		// chopped up; translateLines joins them back into one sentence.
		// 玩家档案这类「图标字体 + 单字符图标」的 tooltip：图标样式在绘制时注入，
		// 翻译后图标会取错格子。整份 tooltip 保持英文，图标 100% 原样（A 方案）。
		for (Component line : lines) {
			String raw = line == null ? "" : line.getString();
			if (raw.contains("Playtime") || raw.contains("游戏时长")
				|| raw.contains("Join date") || raw.contains("加入日期")
				|| raw.contains("Streak Highscore") || raw.contains("连胜最高")) {
				return;
			}
		}
		// LF 路径：tooltip 的文字在 ClientTooltipComponent.create 的序列接缝翻译（逐字符保留 Style），
		// 上游不再重建组件——重建会把颜色/宽度信息压平，这是之前白色说明的根因。
		// 先把服务端拆成相邻多行的描述拼回整句再翻（词典里有整句译文），
		// 按原行数比例回填，行数与行宽观感不变。
		// 乐谱：标题（乐谱）可以翻，下面的曲名/署名保持服务器原样——
		// 曲名与作者是玩家数据，翻了反而认不出是哪张谱。
		if (!lines.isEmpty()
				&& lines.get(0).getString().trim().matches("(?i)^music sheet$")) {
			for (int i = 1; i < lines.size(); i++) {
				Lang.suppressDrawn(lines.get(i).getString(), 600_000L);
			}
		}
		List<Component> translated = Lang.joinWrappedDescriptionLines(lines);
		// Version independent of the dictionary: a tooltip line carrying one of the pack's 1500 px icon
		// glyphs is 1500 px wide, and the tooltip's own background sprite is then stretched across the
		// screen as a translucent band. Those glyphs only make sense inside a scaled pose.
		List<Component> cleaned = Lang.sanitiseTooltipLines(translated);
		if (cleaned != lines) {
			cir.setReturnValue(cleaned);
		}
	}
}
