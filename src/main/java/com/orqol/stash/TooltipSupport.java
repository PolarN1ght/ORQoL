package com.orqol.stash;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** Shared helpers for the tooltip features ported from OR Stash. */
final class TooltipSupport {
	/** Ruby currency glyph used by Origin Realms (U+A8A6). */
	static final String RUBY = "\uA8A6";
	static final int LABEL_COLOR = 0xA7AEBA;
	static final int OK_COLOR = 0x00FF00;
	static final int BAD_COLOR = 0xFF0000;

	private static final NumberFormat PRICE_FORMAT = NumberFormat.getNumberInstance(Locale.US);

	static {
		PRICE_FORMAT.setMinimumFractionDigits(2);
		PRICE_FORMAT.setMaximumFractionDigits(2);
	}

	private TooltipSupport() {
	}

	static Component label(String text) {
		return Component.literal(text).withColor(LABEL_COLOR);
	}

	static Component mark(boolean ok) {
		return Component.literal(ok ? "✔" : "✘").withColor(ok ? OK_COLOR : BAD_COLOR);
	}

	static Component ownership(Boolean owned) {
		return Component.empty().append(label("已拥有: ")).append(owned == null
			? Component.literal("待同步 /orqol cosmetics").withColor(0xFFCC55) : mark(owned));
	}

	/**
	 * Item name as the server sent it. {@code getHoverName()} is translated by OR+'s language
	 * layer, but gesture names, crop tags and custom-block names must be matched against the
	 * server's own tokens.
	 */
	static String rawItemName(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return "";
		}
		Component custom = stack.getCustomName();
		if (custom != null) {
			return custom.getString();
		}
		return stack.getItemName().getString();
	}

	static boolean isPriceLine(Component line) {
		if (line == null) {
			return false;
		}
		String text = line.getString();
		return text.contains("Price:") || text.contains("价格：") || text.contains("价格:");
	}

	/**
	 * Index right after the server's Price line, or the end of the list when the item has no
	 * price. OR Stash uses the same insertion point for all of its added tooltip lines.
	 */
	static int afterPriceLine(List<Component> lines) {
		for (int i = 0; i < lines.size(); i++) {
			if (isPriceLine(lines.get(i))) {
				return i + 1;
			}
		}
		return lines.size();
	}

	/** Whole-number price from the Price line, or null when the line has no digits. */
	static Long priceFromLines(List<Component> lines) {
		for (Component line : lines) {
			if (!isPriceLine(line)) {
				continue;
			}
			String digits = line.getString().replaceAll("\\D", "");
			if (digits.isEmpty()) {
				return null;
			}
			try {
				return Long.parseLong(digits);
			} catch (NumberFormatException e) {
				return null;
			}
		}
		return null;
	}

	static String formatPrice(BigDecimal value) {
		if (value == null) {
			return "???";
		}
		if (value.signum() == 0) {
			return "???";
		}
		if (value.compareTo(BigDecimal.ONE.negate()) <= 0) {
			return "不可交易";
		}
		synchronized (PRICE_FORMAT) {
			return PRICE_FORMAT.format(value.setScale(2, RoundingMode.HALF_DOWN));
		}
	}
}
