package com.orqol.lang;

import com.linguafranca.TextTranslator;
import com.orqol.blocks.OrqolGate;
import com.orqol.client.CustomBlockItemPredictor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Keep the server's catalogue vocabulary separate from the title of a specific stack. */
public final class ItemNames {
	private ItemNames() {}

	private static final String OR_APPLE = "originrealms:golden_apple";
	private record Name(String english, String server) {}
	private static final Map<String, Name> VANILLA = Map.ofEntries(
		Map.entry("minecraft:golden_carrot", new Name("Golden Carrot", "Glistering Carrot")),
		Map.entry("minecraft:golden_apple", new Name("Golden Apple", "Glistering Apple")),
		Map.entry("minecraft:enchanted_golden_apple", new Name("Enchanted Golden Apple", "Enchanted Glistering Apple")),
		Map.entry("minecraft:cooked_cod", new Name("Cooked Cod", "Small Cooked Fish")),
		Map.entry("minecraft:cooked_salmon", new Name("Cooked Salmon", "Cooked Fish")),
		Map.entry("minecraft:tropical_fish", new Name("Tropical Fish", "Raw Butterflyfish")),
		Map.entry("minecraft:tropical_fish_bucket", new Name("Bucket of Tropical Fish", "Bucket of Butterflyfish")),
		Map.entry("minecraft:moss_block", new Name("Moss Block", "Lush Moss Block")),
		Map.entry("minecraft:moss_carpet", new Name("Moss Carpet", "Lush Moss Carpet")),
		Map.entry("minecraft:petrified_oak_slab", new Name("Petrified Oak Slab", "Packed Dirt Slab")),
		Map.entry("minecraft:resin_block", new Name("Block of Resin", "Resin Clump Block")),
		Map.entry("minecraft:bundle", new Name("Bundle", "Bundle")),
		Map.entry("minecraft:bell", new Name("Bell", "Bell")),
		Map.entry("minecraft:light", new Name("Light", "Light"))
	);
	private static final Set<String> LABELS = VANILLA.values().stream()
		.flatMap(n -> Stream.of(n.english(), n.server())).collect(Collectors.toUnmodifiableSet());

	public static boolean isLabel(String text) {
		return text != null && (LABELS.contains(text) || "金苹果".equals(text) || "Mannequin".equals(text));
	}

	/** Match only exact titles. A menu button, a player rename or an unrelated carrier must not inherit the name. */
	public static String title(String id, String text) {
		if ("originrealms:mannequin".equals(id) && "Mannequin".equals(text)) return "人台";
		if (OR_APPLE.equals(id)) {
			return "Golden Apple".equals(text) || "金苹果".equals(text) || "Glistering Apple".equals(text)
				? "起源金苹果" : null;
		}
		Name n = VANILLA.get(id);
		if (n == null || !(text.equals(n.english()) || text.equals(n.server()))) return null;
		return Lang.vanillaName(n.english());
	}

	public static Component hover(ItemStack stack, Component original, String raw) {
		// Most stacks never need a custom-data read. Polymer uses bread for its apple
		// and uses the vanilla golden apple for a number of unrelated foods.
		boolean defaultCarrier = stack.is(net.minecraft.world.item.Items.BREAD) && stack.has(DataComponents.CUSTOM_DATA)
			&& original.getContents() instanceof TranslatableContents key && original.getSiblings().isEmpty()
			&& key.getKey().equals(stack.getItem().getDescriptionId());
		if ((!isLabel(raw) && !defaultCarrier) || !Lang.translationOn() || TextTranslator.autoTranslationSuppressed()
				|| !OrqolGate.isOriginRealms()) return null;
		if (stack.has(DataComponents.CUSTOM_NAME)) return original;
		String id = CustomBlockItemPredictor.polymerId(stack);
		if (id == null) id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
		String zh = defaultCarrier && OR_APPLE.equals(id) ? "起源金苹果" : title(id, raw);
		if (zh == null) return null;
		if (original.getSiblings().isEmpty()) return Component.literal(zh).setStyle(original.getStyle());
		return PackText.rewrite(original, zh);
	}

	public static String searchTerm(String chinese) {
		if ("起源金苹果".equals(chinese)) return "Golden Apple";
		for (Name n : VANILLA.values()) {
			if (chinese.equals(Lang.vanillaName(n.english()))) return n.server();
		}
		return null;
	}
}
