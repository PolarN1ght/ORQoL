package com.orqol;

import com.orqol.hud.RocketBootsData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;

/** Headless checks for the rocket boots NBT parser; run with {@code gradle bootsTest}. */
public final class BootsDataSelfTest {
	private static final Identifier LEATHER = Identifier.withDefaultNamespace("leather_boots");
	private static final Identifier DIAMOND = Identifier.withDefaultNamespace("diamond_boots");
	private static int failures;

	public static void main(String[] args) {
		// legacy Paper layout: PublicBukkitValues container
		RocketBootsData.Data legacy = RocketBootsData.parse(LEATHER, 5.0F, legacyTag(480.0, "rocket_boots_60"));
		expect("legacy detected", legacy.isRocket());
		expectEquals("legacy total", legacy.fuelTotal(), 60);
		expectEquals("legacy remaining (480/12)", legacy.fuelRemaining(), 40.0);

		// root level layout
		RocketBootsData.Data root = RocketBootsData.parse(LEATHER, 5.0F, fuelTag("RocketFuel", 120.0, "rocket_boots_20"));
		expect("root detected", root.isRocket());
		expectEquals("root total", root.fuelTotal(), 20);
		expectEquals("root remaining", root.fuelRemaining(), 10.0);

		// model number is not the trigger: any leather boots carrying fuel data count
		RocketBootsData.Data shifted = RocketBootsData.parse(LEATHER, 7.0F, fuelTag("RocketFuel", 60.0, "rocket_boots_10"));
		expect("model data independent", shifted.isRocket());
		expectEquals("shifted total", shifted.fuelTotal(), 10);

		// float / int fuel encodings
		CompoundTag floatFuel = new CompoundTag();
		floatFuel.putFloat("RocketFuel", 36.0F);
		floatFuel.putString("xcore:item-registry-key", "rocket_boots_12");
		expectEquals("float fuel remaining", RocketBootsData.parse(LEATHER, 5.0F, floatFuel).fuelRemaining(), 3.0);

		CompoundTag intFuel = new CompoundTag();
		intFuel.putInt("RocketFuel", 24);
		intFuel.putString("xcore:item-registry-key", "rocket_boots_12");
		expectEquals("int fuel remaining", RocketBootsData.parse(LEATHER, 5.0F, intFuel).fuelRemaining(), 2.0);

		// zero fuel still shows as a rocket (empty bar)
		RocketBootsData.Data drained = RocketBootsData.parse(LEATHER, 5.0F, fuelTag("RocketFuel", 0.0, "rocket_boots_60"));
		expect("drained detected", drained.isRocket());
		expectEquals("drained remaining", drained.fuelRemaining(), 0.0);

		// renamed keys: fall back to a structural scan
		CompoundTag renamed = new CompoundTag();
		renamed.putDouble("fuel_left", 240.0);
		renamed.putString("registry_id", "rocket_boots_80");
		RocketBootsData.Data heuristic = RocketBootsData.parse(LEATHER, 5.0F, renamed);
		expect("renamed keys detected", heuristic.isRocket());
		expectEquals("renamed keys total", heuristic.fuelTotal(), 80);
		expectEquals("renamed keys remaining", heuristic.fuelRemaining(), 20.0);

		CompoundTag nested = new CompoundTag();
		CompoundTag stats = new CompoundTag();
		stats.putDouble("rocket_fuel", 120.0);
		nested.put("stats", stats);
		nested.putString("xcore:item-registry-key", "rocket_boots_20");
		expectEquals("nested fuel", RocketBootsData.parse(LEATHER, 5.0F, nested).fuelRemaining(), 10.0);

		// cosmetic-only leather boots must not be mistaken for rocket boots
		expectEquals("cosmetic boots", RocketBootsData.parse(LEATHER, 7.0F, legacyTagNoFuel()).fuelTotal(), 0);

		// 26.3: charge lives in durability for the rocket boots model ("Winged Sandals" 261/360)
		RocketBootsData.Data winged = RocketBootsData.parse(LEATHER, 5.0F, null, 360, 99);
		expect("durability detected", winged.isRocket());
		expectEquals("durability total", winged.fuelTotal(), 360);
		expectEquals("durability remaining", winged.fuelRemaining(), 261.0);
		expectEquals("full durability", RocketBootsData.parse(LEATHER, 5.0F, null, 360, 0).fuelRemaining(), 360.0);
		expectEquals("durability needs rocket model", RocketBootsData.parse(LEATHER, 7.0F, null, 360, 99).fuelTotal(), 0);
		expectEquals("no durability", RocketBootsData.parse(LEATHER, 5.0F, null, 0, 0).fuelTotal(), 0);
		expectEquals("nbt wins over durability",
			RocketBootsData.parse(LEATHER, 5.0F, fuelTag("RocketFuel", 120.0, "rocket_boots_20"), 360, 99).fuelTotal(), 20);

		// 26.3 live layout: the polymer stack carries the item id (which names the charge count) and the
		// charge itself is the item's damage. 115 damage of 360 with 30 charges => 245/12 = 20.4 left.
		RocketBootsData.Data polymer = RocketBootsData.parse(LEATHER, 5.0F, polymerTag(115, "originrealms:rocket_boots_30"), 360, 115);
		expect("polymer detected", polymer.isRocket());
		expectEquals("polymer total", polymer.fuelTotal(), 30);
		expectEquals("polymer remaining", polymer.fuelRemaining(), 20.4);
		expectEquals("polymer drained",
			RocketBootsData.parse(LEATHER, 5.0F, polymerTag(360, "originrealms:rocket_boots_30"), 360, 360).fuelRemaining(), 0.0);
		expectEquals("polymer full",
			RocketBootsData.parse(LEATHER, 5.0F, polymerTag(0, "originrealms:rocket_boots_30"), 360, 0).fuelRemaining(), 30.0);

		// 26.3 live capture: the server now sends diamond boots, 288/360 durability.
		String id = "originrealms:rocket_boots_30";
		expectEquals("diamond winged sandals", RocketBootsData.parse(DIAMOND, 5.0F, polymerTag(72, id), 360, 72),
			new RocketBootsData.Data(30, 24.0));
		expectEquals("diamond recharge with changed model", RocketBootsData.parse(DIAMOND, 7.0F, polymerTag(70, id), 360, 70),
			new RocketBootsData.Data(30, 24.2));
		expectEquals("diamond full without model", RocketBootsData.parse(DIAMOND, null, polymerTag(0, id), 360, 0),
			new RocketBootsData.Data(30, 30.0));
		expectEquals("diamond drained still shows row", RocketBootsData.parse(DIAMOND, 5.0F, polymerTag(360, id), 360, 360),
			new RocketBootsData.Data(30, 0.0));
		expectEquals("diamond missing durability", RocketBootsData.parse(DIAMOND, 5.0F, polymerTag(0, id), 0, 0),
			RocketBootsData.Data.NONE);
		expectEquals("diamond model alone", RocketBootsData.parse(DIAMOND, 5.0F, null, 360, 72), RocketBootsData.Data.NONE);
		CompoundTag unrelated = new CompoundTag();
		unrelated.putString("description", id);
		expectEquals("diamond unrelated text", RocketBootsData.parse(DIAMOND, 5.0F, unrelated, 360, 72), RocketBootsData.Data.NONE);
		for (String other : new String[] {"other:rocket_boots_30", "originrealms:rocket_boots_30_skin",
				"originrealms:rocket_boots_0", "originrealms:rocket_boots_99999999999", "originrealms:other_boots"}) {
			expectEquals("diamond reject " + other, RocketBootsData.parse(DIAMOND, 5.0F, polymerTag(72, other), 360, 72),
				RocketBootsData.Data.NONE);
		}

		// rejections
		expectEquals("other boots", RocketBootsData.parse(DIAMOND, 5.0F, fuelTag("RocketFuel", 96.0, "rocket_boots_10")).fuelTotal(), 0);
		expectEquals("no custom data", RocketBootsData.parse(LEATHER, 5.0F, null).fuelTotal(), 0);
		expectEquals("rocket model but no data", RocketBootsData.parse(LEATHER, 5.0F, new CompoundTag()).fuelTotal(), 0);
		expectEquals("other custom data", RocketBootsData.parse(LEATHER, 7.0F, legacyTagNoFuel()).fuelTotal(), 0);
		expectEquals("unparsable key", RocketBootsData.parse(LEATHER, 5.0F, fuelTag("RocketFuel", 120.0, "rocket_boots_")).fuelTotal(), 0);
		expectEquals("zero total", RocketBootsData.parse(LEATHER, 5.0F, fuelTag("RocketFuel", 120.0, "rocket_boots_0")).fuelTotal(), 0);
		expectEquals("negative total", RocketBootsData.parse(LEATHER, 5.0F, fuelTag("RocketFuel", 120.0, "rocket_boots_-3")).fuelTotal(), 0);

		if (failures > 0) {
			System.out.println("FAILED: " + failures + " check(s)");
			System.exit(1);
		}
		System.out.println("all rocket boots data checks passed");
	}

	private static CompoundTag legacyTag(double fuel, String registryKey) {
		CompoundTag bukkit = new CompoundTag();
		bukkit.putDouble("RocketFuel", fuel);
		bukkit.putString("xcore:item-registry-key", registryKey);
		CompoundTag root = new CompoundTag();
		root.put("PublicBukkitValues", bukkit);
		return root;
	}

	private static CompoundTag legacyTagNoFuel() {
		CompoundTag bukkit = new CompoundTag();
		bukkit.putString("Cosmetic", "true");
		CompoundTag root = new CompoundTag();
		root.put("PublicBukkitValues", bukkit);
		return root;
	}

	private static CompoundTag fuelTag(String fuelKey, double fuel, String registryKey) {
		CompoundTag root = new CompoundTag();
		root.putDouble(fuelKey, fuel);
		root.putString("xcore:item-registry-key", registryKey);
		return root;
	}

	private static CompoundTag polymerTag(int damage, String id) {
		CompoundTag components = new CompoundTag();
		components.putInt("minecraft:damage", damage);
		CompoundTag stack = new CompoundTag();
		stack.put("components", components);
		stack.putString("id", id);
		CompoundTag root = new CompoundTag();
		root.put("$polymer:stack", stack);
		return root;
	}

	private static void expect(String name, boolean condition) {
		if (condition) {
			System.out.println("ok   " + name);
		} else {
			failures++;
			System.out.println("FAIL " + name);
		}
	}

	private static void expectEquals(String name, Object actual, Object expected) {
		if (expected.equals(actual)) {
			System.out.println("ok   " + name);
		} else {
			failures++;
			System.out.println("FAIL " + name + ": expected " + expected + ", got " + actual);
		}
	}
}

