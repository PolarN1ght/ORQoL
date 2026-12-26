package com.orqol.hud;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Reads the Origin Realms rocket boots charge data out of an item stack.
 *
 * <p>Current Winged Sandals are diamond boots identified by {@code $polymer:stack.id}.
 * Older versions used leather boots with model 5 and the charge state in the Bukkit payload:
 * <ul>
 *     <li>{@code RocketFuel} - current fuel, 12 units per rocket charge</li>
 *     <li>{@code xcore:item-registry-key} - {@code "rocket_boots_<max>"}</li>
 * </ul>
 *
 * <p>Detection deliberately keys off the <em>data</em> rather than the model number: the server has
 * changed custom model data values before (other gear shares the same base item), so any leather
 * boots carrying rocket fuel are treated as rocket boots. Known layouts are tried in order:
 * {@code PublicBukkitValues} (legacy Paper), the root of {@code custom_data}, and a couple of
 * plausible nested names.
 */
public final class RocketBootsData {
	private static final Identifier DIAMOND_BOOTS = Identifier.withDefaultNamespace("diamond_boots");
	private static final Pattern ROCKET_ID = Pattern.compile("originrealms:rocket_boots_([1-9][0-9]*)");
	public static final Identifier ROCKET_BOOT_ITEM = Identifier.withDefaultNamespace("leather_boots");
	/** Historical custom model data for the rocket boots model. */
	public static final float ROCKET_BOOT_MODEL_DATA = 5.0F;
	public static final double FUEL_PER_CHARGE = 12.0;

	private static final String FUEL_KEY = "RocketFuel";
	private static final String REGISTRY_KEY = "xcore:item-registry-key";
	private static final String[] CONTAINERS = {
		"PublicBukkitValues",
		"public_bukkit_values",
		"itemData",
		"Data"
	};

	public record Data(int fuelTotal, double fuelRemaining) {
		public boolean isRocket() {
			return fuelTotal > 0;
		}

		public static final Data NONE = new Data(0, 0.0);
	}

	private RocketBootsData() {
	}

	public static Data read(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return Data.NONE;
		}
		return parse(BuiltInRegistries.ITEM.getKey(stack.getItem()), customModelData(stack), customData(stack),
			stack.getMaxDamage(), stack.getDamageValue());
	}

	/** Pure parser without durability information (kept for tests and simple call sites). */
	public static Data parse(Identifier itemId, Float customModelData, CompoundTag itemCustomData) {
		return parse(itemId, customModelData, itemCustomData, 0, 0);
	}

	/**
	 * Pure parser: no registries, no items, just the inputs the server controls.
	 *
	 * <p>On 26.3 the rocket boots ("Winged Sandals") no longer carry a {@code RocketFuel} NBT value:
	 * the charge is the item's durability. Only legacy leather boots may fall back to the model alone.
	 */
	public static Data parse(Identifier itemId, Float customModelData, CompoundTag itemCustomData,
			int maxDamage, int damage) {
		if (DIAMOND_BOOTS.equals(itemId)) {
			// Never apply the legacy model or loose NBT heuristics to ordinary diamond boots.
			if (itemCustomData == null) {
				return Data.NONE;
			}
			String id = itemCustomData.getCompound("$polymer:stack").map(tag -> tag.getStringOr("id", "")).orElse("");
			var match = ROCKET_ID.matcher(id);
			if (!match.matches()) {
				return Data.NONE;
			}
			try {
				return fromDurability(Integer.parseInt(match.group(1)), maxDamage, damage);
			} catch (NumberFormatException overflow) {
				return Data.NONE;
			}
		}
		if (!ROCKET_BOOT_ITEM.equals(itemId)) {
			return Data.NONE;
		}
		int total = 0;
		double charges = -1.0;
		if (itemCustomData != null) {
			for (CompoundTag container : candidates(itemCustomData)) {
				Data data = fromContainer(container);
				if (data.isRocket()) {
					return data;
				}
			}
			// Last resort: the server renamed the keys. Look for any "rocket_boots_<n>" string plus a
			// numeric value whose key smells like fuel, anywhere in the payload (bounded depth).
			Scan scan = new Scan();
			scan.walk(itemCustomData, 0);
			total = scan.total;
			if (scan.fuel > 0) {
				charges = Math.ceil(scan.fuel / FUEL_PER_CHARGE);
			}
		}
		if (total > 0) {
			return charges >= 0 ? new Data(total, charges) : fromDurability(total, maxDamage, damage);
		}
		if (usesDurabilityAsFuel(customModelData, maxDamage)) {
			int remaining = Math.max(0, maxDamage - damage);
			return new Data(maxDamage, remaining);
		}
		return Data.NONE;
	}

	private static Data fromDurability(int total, int maxDamage, int damage) {
		if (maxDamage <= 0) {
			return Data.NONE;
		}
		double remaining = (maxDamage - Math.clamp(damage, 0, maxDamage)) * (double) total / maxDamage;
		return new Data(total, Math.round(remaining * 10.0) / 10.0);
	}

	/** The 26.3 "Winged Sandals" store their charge in durability instead of NBT. */
	public static boolean usesDurabilityAsFuel(Float customModelData, int maxDamage) {
		return maxDamage > 0 && customModelData != null && customModelData == ROCKET_BOOT_MODEL_DATA;
	}

	private static final class Scan {
		private int total;
		private double fuel;

		void walk(CompoundTag tag, int depth) {
			if (depth > 3) {
				return;
			}
			for (String key : tag.keySet()) {
				var string = tag.getString(key);
				if (string.isPresent()) {
					int parsed = parseRegistryKey(string.get());
					if (parsed > 0) {
						total = parsed;
					}
					continue;
				}
				var number = numeric(tag, key);
				if (number != null && fuel == 0 && looksLikeFuel(key)) {
					fuel = number;
				}
				var nested = tag.getCompound(key);
				if (nested.isPresent()) {
					walk(nested.get(), depth + 1);
				}
			}
		}

		private static Double numeric(CompoundTag tag, String key) {
			var asDouble = tag.getDouble(key);
			if (asDouble.isPresent()) {
				return asDouble.get();
			}
			var asFloat = tag.getFloat(key);
			if (asFloat.isPresent()) {
				return (double) asFloat.get();
			}
			var asInt = tag.getInt(key);
			return asInt.map(Integer::doubleValue).orElse(null);
		}

		private static boolean looksLikeFuel(String key) {
			String lower = key.toLowerCase(java.util.Locale.ROOT);
			return lower.contains("fuel") || lower.contains("charge");
		}

		private static int parseRegistryKey(String value) {
			int index = value.indexOf("rocket_boots_");
			if (index < 0) {
				return 0;
			}
			String tail = value.substring(index + "rocket_boots_".length()).trim();
			int end = 0;
			while (end < tail.length() && Character.isDigit(tail.charAt(end))) {
				end++;
			}
			if (end == 0) {
				return 0;
			}
			try {
				return Integer.parseInt(tail.substring(0, end));
			} catch (NumberFormatException e) {
				return 0;
			}
		}
	}

	private static List<CompoundTag> candidates(CompoundTag tag) {
		List<CompoundTag> containers = new ArrayList<>(CONTAINERS.length + 1);
		for (String name : CONTAINERS) {
			tag.getCompound(name).ifPresent(containers::add);
		}
		containers.add(tag);
		return containers;
	}

	private static Data fromContainer(CompoundTag container) {
		// Both pieces must live in the same container; otherwise let the structural scan look for a
		// nested/renamed layout instead of reporting a bogus zero.
		if (!container.contains(FUEL_KEY)) {
			return Data.NONE;
		}
		double fuel = readNumber(container, FUEL_KEY);
		double fuelRemaining = Math.ceil(fuel / FUEL_PER_CHARGE);
		String registryKey = container.getStringOr(REGISTRY_KEY, container.getStringOr("item-registry-key", ""));
		int fuelTotal;
		try {
			fuelTotal = Integer.parseInt(registryKey.replace("rocket_boots_", ""));
		} catch (NumberFormatException e) {
			return Data.NONE;
		}
		return fuelTotal > 0 ? new Data(fuelTotal, fuelRemaining) : Data.NONE;
	}

	private static double readNumber(CompoundTag tag, String key) {
		var asDouble = tag.getDouble(key);
		if (asDouble.isPresent()) {
			return asDouble.get();
		}
		var asFloat = tag.getFloat(key);
		if (asFloat.isPresent()) {
			return asFloat.get();
		}
		return tag.getIntOr(key, 0);
	}

	public static Float customModelData(ItemStack stack) {
		CustomModelData modelData = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		return modelData == null ? null : modelData.getFloat(0);
	}

	public static CompoundTag customData(ItemStack stack) {
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		return data == null || data.isEmpty() ? null : data.copyTag();
	}

	/** Human readable description of an item, used only for diagnostics. */
	public static String describe(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return "<empty>";
		}
		CompoundTag tag = customData(stack);
		String raw = tag == null ? "<no custom data>" : tag.toString();
		if (raw.length() > 400) {
			raw = raw.substring(0, 400) + "…";
		}
		int maxDamage = stack.getMaxDamage();
		String durability = maxDamage > 0
			? (maxDamage - stack.getDamageValue()) + "/" + maxDamage
			: "none";
		return BuiltInRegistries.ITEM.getKey(stack.getItem()) + " cmd=" + customModelData(stack)
			+ " durability=" + durability + " custom_data=" + raw;
	}

	/** Full component dump for {@code /orqol debug}. */
	public static String dump(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return "<empty>";
		}
		String components = stack.getComponents().toString();
		if (components.length() > 600) {
			components = components.substring(0, 600) + "…";
		}
		return components;
	}
}
