package com.orqol.client;

import com.orqol.OrQol;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 拍卖行成交提示音：自己的拍卖品卖掉时播一声（OR 自带音效 {@code custom.soundeffect.ruby.gain}）。
 *
 * <p>消息形如 {@code <图标> <名字> bought your 3x Diamond for 1,200 rubies!}。中文词典会把这行
 * 翻成中文，所以必须在**翻译之前**用原文匹配。
 */
public final class AuctionPing {
	private static final Pattern PURCHASE = Pattern.compile(
		"bought your (?<amount>[\\d,]+)x (?<item>[\\w ]+) for (?<rubies>[\\d,]+) rubies",
		Pattern.CASE_INSENSITIVE);
	private static final SoundEvent SOUND =
		SoundEvent.createVariableRangeEvent(Identifier.withDefaultNamespace("custom.soundeffect.ruby.gain"));

	private static boolean loggedOnce;

	private AuctionPing() {
	}

	/** 聊天入口调用；只在 Origin Realms 且开启时生效。 */
	public static void inspect(Component message) {
		if (message == null) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null || !com.orqol.config.OrqolConfig.get().auctionPing) {
			return;
		}
		if (!com.orqol.blocks.OrqolGate.isOriginRealms()) {
			return;
		}
		String text = message.getString();
		if (text == null || text.isEmpty() || text.length() > 400) {
			return;
		}
		String lower = text.toLowerCase(Locale.ROOT);
		if (!lower.contains("bought your") && !text.contains("购买了你的")) {
			return;
		}
		Matcher matcher = PURCHASE.matcher(text);
		if (!matcher.find()) {
			return;
		}
		minecraft.player.playSound(SOUND, 1.0F, 1.0F);
		if (!loggedOnce) {
			loggedOnce = true;
			OrQol.LOGGER.info("[ORQoL] 拍卖成交提示音已触发: {}", matcher.group());
		}
	}
}
