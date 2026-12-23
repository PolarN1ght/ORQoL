package com.orqol.stash;

import com.orqol.config.OrqolConfig;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;

/** "Price per Item": append the per-piece price to a stacked item's tooltip. */
final class PricePerItem {
	private PricePerItem() {
	}

	static Component line(ItemStack stack, List<Component> lines) {
		if (stack == null || stack.isEmpty() || stack.getCount() <= 1) {
			return null;
		}
		if (!StashGate.active(OrqolConfig.get().pricePerItem)) {
			return null;
		}
		Long total = TooltipSupport.priceFromLines(lines);
		if (total == null) {
			return null;
		}
		BigDecimal unit = unitPrice(total, stack.getCount());
		MutableComponent line = Component.empty();
		line.append(TooltipSupport.label("单价: "));
		line.append(Component.literal(TooltipSupport.formatPrice(unit) + " " + TooltipSupport.RUBY));
		return line;
	}

	static BigDecimal unitPrice(long total, int count) {
		if (count <= 0) {
			return BigDecimal.ZERO;
		}
		return BigDecimal.valueOf(total)
			.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
	}
}
