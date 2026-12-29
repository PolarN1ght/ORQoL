package com.orqol.mixin;

import com.linguafranca.Channel;
import com.linguafranca.TextTranslator;
import com.orqol.lang.Lang;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 世界浮空字（text_display）的**按行翻译**。
 *
 * <p>为什么按行：主城的标牌是「图标 + 英文」混排的一块多行文本，例如
 * {@code "Business Outfit\n꣠1,658 1,950\n15% off the full outfit\n\nClick to Purchase"}。
 * 整块替换会连图标字形一起重建，字体对不上就整段消失——这正是主城“粒子/字母串”消失的根因。
 *
 * <p>规则：
 * <ul>
 *   <li>按 {@code \n} 拆行，**只有纯可打印 ASCII 且长度 ≥ 3 的行**才查词库，命中才替换；</li>
 *   <li>行首/行尾的图标字形原样保留；行中间有图标的行、纯数字行、单字符行原样保留；</li>
 *   <li><b>保持原有组件嵌套与每一层的样式</b>：颜色常常写在父组件上、由子节点继承，
 *       摊平成一层会让继承链断开、颜色全部丢失（6.1.7 的回归点）；</li>
 *   <li>没有任何一行命中时返回**原组件实例**，渲染状态与布局完全不变。</li>
 * </ul>
 */
@Mixin(Display.TextDisplay.class)
public abstract class TextDisplayTranslateMixin {

	@Inject(method = "getText", at = @At("RETURN"), cancellable = true, require = 0)
	private void orqol$text(CallbackInfoReturnable<Component> cir) {
		if (!com.orqol.lang.Lang.translationOn()) {
			return;
		}
		Component original = cir.getReturnValue();
		if (original == null) {
			return;
		}
		try {
			Component labelled = com.orqol.lang.HudText.world(original);
			if (labelled != original) {
				cir.setReturnValue(labelled);
				return;
			}
			// A stock line can be split across sibling runs; resolve the whole component
			// first so the per-node pass cannot translate the lone LEFT as 左手.
			if (Lang.containsStockLine(original.getString())) {
				Component whole = Lang.translateHologramCached(original);
				if (whole != null && whole != original
						&& !whole.getString().equals(original.getString())) {
					cir.setReturnValue(whole);
					return;
				}
			}
			boolean[] changed = {false};
			Component out = rebuild(original, changed);
			if (changed[0] && out != null) {
				cir.setReturnValue(out);
			}
		} catch (Throwable ignored) {
			// 任何异常都退回原文：宁可显示英文，也不要把世界文字弄没。
		}
	}

	/** 按原结构重建：同样的嵌套层级、同样的每层样式，只替换能翻译的整行文本。 */
	private static Component rebuild(Component src, boolean[] changed) {
		MutableComponent node;
		if (src.getContents() instanceof PlainTextContents plain) {
			node = Component.literal(translateLines(plain.text(), changed)).setStyle(src.getStyle());
		} else {
			// 非纯文本节点（translate / keybind 等）：保留内容与样式，绝不重建。
			node = src.copy();
			node.getSiblings().clear();
		}
		for (Component sibling : src.getSiblings()) {
			node.append(rebuild(sibling, changed));
		}
		return node;
	}

	private static String translateLines(String text, boolean[] changed) {
		String[] lines = text.split("\n", -1);
		if (lines.length == 0) {
			return text;
		}
		StringBuilder sb = new StringBuilder(text.length());
		for (int i = 0; i < lines.length; i++) {
			if (i > 0) {
				sb.append('\n');
			}
			String translated = translateLine(lines[i]);
			if (translated != null) {
				sb.append(translated);
				changed[0] = true;
			} else {
				sb.append(lines[i]);
			}
		}
		return sb.toString();
	}

	/**
	 * 只翻“纯可打印 ASCII 且够长”的行；行首/行尾的图标字形原样保留。
	 * 行的中间仍有图标（例如 {@code "Price: <icon> 3,000"}）时保持原样。
	 */
	private static String translateLine(String line) {
		if (line.isEmpty() || line.length() < 3) {
			return null;
		}
		int start = 0;
		while (start < line.length() && Lang.isIconCharPublic(line.charAt(start))) {
			start++;
		}
		int end = line.length();
		while (end > start && Lang.isIconCharPublic(line.charAt(end - 1))) {
			end--;
		}
		String prefix = line.substring(0, start);
		String core = line.substring(start, end);
		String suffix = line.substring(end);
		if (core.length() < 3) {
			return null;
		}
		for (int i = 0; i < core.length(); i++) {
			char c = core.charAt(i);
			if (c < 0x20 || c > 0x7E) {
				return null;
			}
		}
		Component probe = Component.literal(core);
		Component zh = TextTranslator.withChannel(Channel.WORLD,
			() -> Lang.translateHologramCached(probe));
		if (zh == null || zh == probe) {
			return null;
		}
		String text = zh.getString();
		if (text.isBlank() || text.equals(core)) {
			return null;
		}
		return prefix + text + suffix;
	}
}
