package com.orqol.render;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/** Read only appearance data. Never restore an entity, inventory or passenger tree from an item. */
record CaptureNetContents(String species, boolean baby, String skin, CompoundTag appearance) {
	private static final List<String> APPEARANCE_KEYS = List.of("Age", "IsBaby", "Variant", "variant", "Type",
		"RabbitType", "CatType", "Color", "Sheared", "Size", "PuffState", "Pattern", "CollarColor",
		"MainGene", "HiddenGene", "Markings", "HasLeftHorn", "HasRightHorn", "HasPumpkin", "SnowDay");

	static CaptureNetContents read(ItemStack stack) {
		var custom = stack.get(DataComponents.CUSTOM_DATA);
		if (custom == null) return null;
		var item = custom.copyTag().getCompoundOrEmpty("$polymer:stack");
		if (!"originrealms:capture_net_captured".equals(item.getStringOr("id", ""))) return null;
		var values = item.getCompoundOrEmpty("components").getCompoundOrEmpty("minecraft:custom_data")
			.getCompoundOrEmpty("PublicBukkitValues");
		var saved = entityData(values);
		// The catalogue also has a generic filled-net icon with no occupant. Its model number is shared.
		String species = "";
		for (var line : stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines()) {
			String text = line.getString().strip();
			if (text.startsWith("Mob: ")) {
				species = key(text.substring(5));
				break;
			}
		}
		if (species.isEmpty()) species = key(saved.getStringOr("id", ""));
		if (species.isEmpty()) return null;
		boolean baby = species.startsWith("baby_") || saved.getBooleanOr("IsBaby", false)
			|| saved.getBooleanOr("is_baby", false) || saved.getIntOr("Age", saved.getIntOr("age", 0)) < 0;
		if (species.startsWith("baby_") && !species.equals("baby_ghast")) species = species.substring(5);
		species = switch (species) {
			case "wolf_tamed", "tamed_wolf" -> "wolf";
			case "sea_turtle" -> "turtle";
			case "pumpkin_spirit_elder" -> "elder_pumpkin_spirit";
			case "grim_cursed" -> "cursed_grim";
			case "pyrotechnic" -> "pyro_bandit";
			case "wrangler" -> "lasso_bandit";
			default -> species;
		};
		var appearance = new CompoundTag();
		for (String name : APPEARANCE_KEYS) {
			var value = saved.get(name);
			if (value == null) value = saved.get(name.toLowerCase(Locale.ROOT));
			if (value instanceof NumericTag || value instanceof StringTag s && s.value().length() <= 80)
				appearance.put(name, value);
		}
		if (baby) {
			appearance.putInt("Age", -24000);
			appearance.putBoolean("IsBaby", true);
		}
		String skin = variant(species, values);
		if (skin.isEmpty()) skin = variant(species, saved.getCompoundOrEmpty("BukkitValues"));
		if (skin.isEmpty()) skin = variant(species, saved.getCompoundOrEmpty("PublicBukkitValues"));
		if (skin.isEmpty()) skin = variant(species, saved);
		if (species.equals("fox") && skin.equals("snow")) appearance.putString("Type", "snow");
		return new CaptureNetContents(species, baby, skin, appearance);
	}

	private static CompoundTag entityData(CompoundTag values) {
		var bytes = values.getByteArray("CapturedEntity").orElse(null);
		if (bytes == null || bytes.length < 10 || bytes.length > 65536) return new CompoundTag();
		try {
			return NbtIo.readCompressed(new ByteArrayInputStream(bytes), new NbtAccounter(512 * 1024, 32));
		} catch (IOException | RuntimeException ignored) {
			// Some servers send only the public Mob line. It still identifies the species.
			return new CompoundTag();
		}
	}

	private static String variant(String species, CompoundTag tag) {
		for (String field : tag.keySet()) {
			String name = key(field).replace("_", "");
			if (name.equals("skin") || name.equals("mobskin") || name.equals("variant") || name.equals("mobvariant")
					|| name.equals(species.replace("_", "") + "variant") || name.equals("petvariant")
					|| name.equals("custommobvariant") || name.equals("texture") || name.equals("petcosmetic")
					|| (name.equals("color") && (species.equals("sheepuff") || species.equals("tuff_golem")))) {
				String id = key(tag.getStringOr(field, ""));
				if (!id.isEmpty()) return id.startsWith(species + "_") ? id.substring(species.length() + 1) : id;
			}
		}
		return "";
	}

	private static String key(String value) {
		if (value.length() > 96) return "";
		String shortName = value.substring(value.lastIndexOf(':') + 1).strip().toLowerCase(Locale.ROOT);
		return shortName.replace(' ', '_').replace('-', '_');
	}
}
