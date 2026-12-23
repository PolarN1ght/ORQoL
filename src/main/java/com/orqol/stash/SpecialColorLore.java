package com.orqol.stash;

import com.orqol.config.OrqolConfig;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.FireworkExplosion;

/**
 * "Special Color Lore": flag paintable items whose colour is not one of the selectable
 * Origin Realms paint shades.
 */
final class SpecialColorLore {
	/** The 9 x 7 selectable paint shades (Origin Realms painting table). */
	private static final Set<Integer> SELECTABLE_PAINT = Set.of(
		13324616, 11293523, 13319210, 11218731, 9900312, 8927807, 7152162,
		16423772, 15238200, 16613660, 15752739, 10511422, 8606770, 8932164,
		16769669, 16762726, 16179281, 16236577, 15180071, 16293157, 12088320,
		16754910, 16486064, 16737932, 13522360, 11693210, 13649529, 12661577,
		16777215, 13421772, 11711154, 10066329, 6710886, 5000268, 3355443,
		9681487, 6010202, 7582489, 5994518, 6584908, 5077600, 4347188,
		13330169, 8799149, 13933055, 9597668, 9266071, 9258373, 6109291,
		6912482, 3832997, 3565217, 6118815, 5136766, 4279707, 3558760,
		11591653, 8509648, 4110557, 7644362, 1481628, 2331003, 5534851);

	private SpecialColorLore() {
	}

	static Component line(ItemStack stack, List<Component> lines) {
		if (stack == null || stack.isEmpty()) {
			return null;
		}
		if (!StashGate.active(OrqolConfig.get().specialColorLore)) {
			return null;
		}
		if (!isPaintable(stack, lines)) {
			return null;
		}
		String name = TooltipSupport.rawItemName(stack).toLowerCase(Locale.ROOT);
		if (GestureLore.isGestureToken(stack) || name.contains("cosmetic token")) {
			return null;
		}
		FireworkExplosion explosion = stack.get(DataComponents.FIREWORK_EXPLOSION);
		if (explosion == null || explosion.colors().isEmpty()) {
			return null;
		}
		int color = explosion.colors().getInt(0);
		if (SELECTABLE_PAINT.contains(color)) {
			return null;
		}
		MutableComponent line = Component.empty();
		line.append(TooltipSupport.label("特殊颜色: "));
		line.append(TooltipSupport.mark(true));
		return line;
	}

	private static boolean isPaintable(ItemStack stack, List<Component> lines) {
		for (Component line : lines) {
			String text = line.getString();
			if (text.contains("PAINTABLE") || text.indexOf('\uA45E') >= 0 || text.contains("可染色")) {
				return true;
			}
		}
		return false;
	}
}
