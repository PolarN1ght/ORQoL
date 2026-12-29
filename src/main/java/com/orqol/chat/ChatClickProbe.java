package com.orqol.chat;

import com.orqol.client.ChatOrigin;
import com.orqol.mixin.ChatComponentAccessor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.StringSplitter;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.TextAlignment;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix3x2f;
import org.joml.Vector2f;

import java.util.List;

/** 右键时采集可见行，悬停时直接复用原版命中的那一行。 */
public final class ChatClickProbe implements ActiveTextCollector {
	private final Font font;
	private final List<GuiMessage.Line> lines;
	private final String self;
	private final Vector2f cursor;
	private Parameters parameters = new Parameters(new Matrix3x2f());
	private String result;

	private ChatClickProbe(Font font, List<GuiMessage.Line> lines, String self, double x, double y) {
		this.font = font;
		this.lines = lines;
		this.self = self;
		this.cursor = new Vector2f((float) x, (float) y);
	}

	public static String nameAt(Minecraft mc, ChatComponent.DisplayMode mode, double x, double y) {
		if (mc == null || mc.player == null || mc.gui == null || mc.font == null
				|| mode != ChatComponent.DisplayMode.FOREGROUND) return null;
		var hud = mc.gui.hud;
		var chat = hud.getChat();
		var lines = ((ChatComponentAccessor) chat).orqol$trimmedMessages();
		var probe = new ChatClickProbe(mc.font, lines, mc.player.getGameProfile().name(), x, y);
		chat.captureClickableText(probe, mc.getWindow().getGuiScaledHeight(), hud.getGuiTicks(), mode);
		return probe.result;
	}

	@Override public Parameters defaultParameters() { return parameters; }
	@Override public void defaultParameters(Parameters parameters) { this.parameters = parameters; }

	@Override
	public void accept(TextAlignment alignment, int x, int y, Parameters params, FormattedCharSequence seq) {
		if (result != null || params.opacity() <= 0) return;
		if (params.scissor() != null && !params.scissor().containsPoint((int) cursor.x, (int) cursor.y)) return;
		var local = params.pose().invert(new Matrix3x2f()).transformPosition(new Vector2f(cursor));
		if (local.y < y || local.y >= y + font.lineHeight) return;
		float column = local.x - alignment.calculateLeft(x, font, seq);
		result = nameOnRow(lines, seq, self, font.getSplitter(), column);
	}

	public static boolean isPlayerName(Minecraft mc, FormattedCharSequence seq, float column) {
		var lines = ((ChatComponentAccessor) mc.gui.hud.getChat()).orqol$trimmedMessages();
		return nameOnRow(lines, seq, mc.player.getGameProfile().name(), mc.font.getSplitter(), column) != null;
	}

	static String nameOnRow(List<GuiMessage.Line> lines, FormattedCharSequence seq, String self,
			StringSplitter widths, float column) {
		for (int i = 0; i < lines.size(); i++) {
			if (lines.get(i).content() == seq) {
				return nameOnLine(lines, i, self, widths, column);
			}
		}
		return null;
	}

	/** 同一条消息折行后倒序存放。按原消息核对前缀，正文续行里的 “Bob: ...” 不能改投。 */
	static String nameOnLine(List<GuiMessage.Line> lines, int index, String self, StringSplitter widths, float column) {
		var parent = lines.get(index).parent();
		String raw = ChatFormatting.stripFormatting(parent.content().getString());
		var target = ChatOrigin.clickName(raw, self);
		if (target == null) return null;

		int first = index;
		while (first + 1 < lines.size() && lines.get(first + 1).parent() == parent) first++;
		int offset = 0;
		int end = target.start() + target.name().length();
		for (int i = first; i >= index; i--) {
			var seq = lines.get(i).content();
			String text = plain(seq);
			// 折行会丢弃分隔空格，并可能在下一行增加缩进。
			int indent = skipSpaces(text, 0);
			offset = skipSpaces(raw, offset);
			if (offset >= end) return null;
			int count = Math.min(text.length() - indent, end - offset);
			if (!raw.regionMatches(offset, text, indent, count)) return null;
			if (i == index) {
				int start = Math.max(0, target.start() - offset);
				if (start >= count) return null;
				float left = widthBefore(widths, seq, indent + start);
				float right = widthBefore(widths, seq, indent + count);
				return column >= left && column < right ? target.name() : null;
			}
			offset += count;
		}
		return null;
	}

	private static int skipSpaces(String s, int offset) {
		while (offset < s.length() && Character.isWhitespace(s.charAt(offset))) offset++;
		return offset;
	}

	private static float widthBefore(StringSplitter widths, FormattedCharSequence seq, int end) {
		if (end == 0) return 0;
		// 各组件的字符索引会重新计数，保留原样式并按整行的 UTF-16 位置截取。
		FormattedCharSequence prefix = sink -> {
			int[] length = {0};
			return seq.accept((index, style, cp) -> {
				length[0] += Character.charCount(cp);
				return length[0] <= end && sink.accept(index, style, cp);
			});
		};
		return widths.stringWidth(prefix);
	}

	private static String plain(FormattedCharSequence seq) {
		var text = new StringBuilder();
		seq.accept((index, style, cp) -> {
			text.appendCodePoint(cp);
			return true;
		});
		return text.toString();
	}

	@Override
	public void acceptScrolling(Component text, int x, int y, int width, int height, int scrollOffset,
			Parameters parameters) {}
}
