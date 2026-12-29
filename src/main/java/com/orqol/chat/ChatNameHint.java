package com.orqol.chat;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

import java.util.ArrayList;
import java.util.List;

/** 只标记本次绘制命中的玩家名，等原版生成玩家信息后再加末行。 */
public interface ChatNameHint {
	Component HINT = Component.literal("右键固定与该玩家私聊").withStyle(ChatFormatting.GRAY);

	void orqol$markDmName(Style style);

	static <T> List<T> append(List<T> original, T hint) {
		var lines = new ArrayList<>(original);
		lines.add(hint);
		return lines;
	}
}
