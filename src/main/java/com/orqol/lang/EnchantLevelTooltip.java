package com.orqol.lang;

import com.orqol.blocks.OrqolGate;
import com.orqol.client.CustomBlockItemPredictor;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Adds one summary in visible tooltip order. Never changes the stack or its lore. */
public final class EnchantLevelTooltip {
	private EnchantLevelTooltip() {}

	private static final List<String> ROMAN = List.of("?", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X");
	private record Level(String name, int current, int maximum, boolean book) {
		boolean show() {
			return maximum > 0 && (book || (current > 0 && current < maximum));
		}

		String displayName(boolean chinese) {
			if (!chinese) return name;
			// Match the visible enchantment, e.g. Leech I is 吸血 I even though Leech alone is 水蛭.
			String suffix = " " + numeral(current);
			String row = Lang.dictionaryExact(name + suffix);
			if (row != null && row.endsWith(suffix)) return row.substring(0, row.length() - suffix.length());
			String translated = Lang.dictionaryExact(name);
			return translated == null ? name : translated;
		}
	}

	public static List<Component> add(ItemStack stack, String id, List<Component> lines) {
		if (stack.isEmpty() || Lang.rawMode() || Lang.safeMode() || !OrqolGate.isOriginRealms()) return lines;
		TooltipDisplay display = stack.getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT);
		if (display.hideTooltip()) return lines;
		boolean lore = display.shows(DataComponents.LORE)
			&& !stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines().isEmpty();
		boolean nativeLevels = stack.isEnchanted()
			|| !stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY).isEmpty();
		if (!lore && !nativeLevels) return lines;

		// getHoverName() may be translated already. The server's original title identifies
		// the enchantment, whereas the Polymer suffix is a book model, not a level cap.
		Level book = null;
		if (lore && (id == null || isBook(id))) {
			Component name = stack.getCustomName();
			if (name == null) name = stack.getItemName();
			Level title = parse(plain(name), true);
			if (title.maximum > 0) {
				if (id == null) id = CustomBlockItemPredictor.polymerId(stack);
				if (id != null && isBook(id)) book = title;
			}
		}

		int after = 0;
		boolean slots = false;
		List<Level> levels = new ArrayList<>();
		for (int i = 1; i < lines.size(); i++) {
			String text = plain(lines.get(i));
			if (hasMaximum(text)) return lines; // OR's enchantment guide already supplies this.
			if (book != null || !lore) continue;
			if (text.startsWith("Enchant Slots:") || text.startsWith("附魔槽：")) {
				slots = true;
			} else if (slots && text.startsWith("+ ")) {
				String entry = text.substring(2).strip();
				if (!entry.equals("Available Slot") && !entry.equals("可用槽位")) {
					levels.add(parse(entry, false));
				}
				after = i + 1;
			} else if (slots && (after > 0 || !text.isEmpty())) {
				slots = false;
			}
		}
		if (book != null) {
			levels.add(book);
			after = 1;
		} else if (after == 0 && nativeLevels) {
			// Native enchantments may be hidden, or sorted differently from the component map.
			Map<String, Level> visible = new HashMap<>();
			collect(stack, display, DataComponents.STORED_ENCHANTMENTS, visible);
			collect(stack, display, DataComponents.ENCHANTMENTS, visible);
			for (int i = 1; i < lines.size() && !visible.isEmpty(); i++) {
				Level level = visible.remove(plain(lines.get(i)));
				if (level != null) {
					levels.add(level);
					after = i + 1;
				}
			}
		}
		levels.removeIf(level -> !level.show());
		if (levels.isEmpty() || Lang.isEnchantCandidateStack(stack)) return lines;
		List<Component> result = new ArrayList<>(lines);
		result.add(after, summary(levels, Lang.translationOn()));
		return result;
	}

	private static boolean isBook(String id) {
		return id.startsWith("originrealms:enchanted_book_level_") || id.equals("originrealms:enchanted_book");
	}

	private static String plain(Component line) {
		if (line == null) return "";
		String text = line.getString();
		return (text.indexOf('§') < 0 ? text : ChatFormatting.stripFormatting(text)).strip();
	}

	private static boolean hasMaximum(String text) {
		if (text.startsWith("+ ")) text = text.substring(2).stripLeading();
		return text.startsWith("最高等级") || text.startsWith("最大等级")
			|| text.regionMatches(true, 0, "Maximum level", 0, 13)
			|| text.regionMatches(true, 0, "Max level", 0, 9);
	}

	private static void collect(ItemStack stack, TooltipDisplay display, DataComponentType<ItemEnchantments> type,
			Map<String, Level> visible) {
		if (!display.shows(type)) return;
		ItemEnchantments enchantments = stack.getOrDefault(type, ItemEnchantments.EMPTY);
		for (var entry : enchantments.entrySet()) {
			var holder = entry.getKey();
			int current = entry.getIntValue();
			visible.put(plain(Enchantment.getFullname(holder, current)),
				new Level(plain(holder.value().description()), current, holder.value().getMaxLevel(),
					type == DataComponents.STORED_ENCHANTMENTS));
		}
	}

	private static String numeral(int value) {
		return value > 0 && value < ROMAN.size() ? ROMAN.get(value) : Integer.toString(value);
	}

	private static Component summary(List<Level> levels, boolean chinese) {
		boolean multiple = levels.size() > 1;
		String label = chinese ? "最高等级：" : (multiple ? "Maximum levels: " : "Maximum level: ");
		var line = Component.literal(label).withStyle(ChatFormatting.GRAY);
		for (int i = 0; i < levels.size(); i++) {
			if (i > 0) line.append(chinese ? "、" : ", ");
			Level level = levels.get(i);
			String name = level.book && !multiple ? "" : level.displayName(chinese) + " ";
			line.append(Component.literal(name + numeral(level.maximum)).withStyle(ChatFormatting.GOLD));
		}
		return line;
	}

	private static Level parse(String text, boolean book) {
		int split = text.lastIndexOf(' ');
		int current = 0;
		if (split >= 0) {
			String suffix = text.substring(split + 1);
			if (suffix.length() == 1 && suffix.charAt(0) >= 'Ⅰ' && suffix.charAt(0) <= 'Ⅹ') {
				current = suffix.charAt(0) - 'Ⅰ' + 1;
			} else {
				current = ROMAN.indexOf(suffix);
			}
			if (current > 0) text = text.substring(0, split).stripTrailing();
		}
		return new Level(text, current, maximum(text), book);
	}

	// OR sends custom enchantments as plain text. Caps follow the server's enchantment
	// guide and the 26.3 enchantment definitions, not the highest item seen in a chest.
	private static int maximum(String name) {
		return switch (name) {
			case "Aqua Affinity", "Auto Smelt", "Binding Curse", "Channeling", "Flame", "Infinity",
				"Mending", "Multishot", "Silk Touch", "Siphon", "Sneak", "Timber", "Vanishing Curse" -> 1;
			case "Fire Aspect", "Frost Walker", "Knockback", "Punch", "Vaulting" -> 2;
			case "Backstab", "Burst", "Depth Strider", "Excavating", "Fortune", "Looting", "Loyalty",
				"Luck of the Sea", "Lucky Orb", "Lunge", "Lure", "Marathon", "Orb Harvester", "Quick Charge",
				"Respiration", "Retreat", "Riptide", "Soul Collector", "Soul Speed", "Sowing", "Sweeping Edge",
				"Swift Sneak", "Thorns", "Unbreaking", "Wind Burst", "Yielding" -> 3;
			case "Blast Protection", "Breach", "Double Hit", "Explosive", "Feather Falling", "Fire Protection",
				"Leech", "Piercing", "Projectile Protection", "Protection" -> 4;
			case "Bane of Arthropods", "Density", "Efficiency", "Impaling", "Petrify", "Power", "Sharpness", "Smite" -> 5;
			default -> 0;
		};
	}
}
