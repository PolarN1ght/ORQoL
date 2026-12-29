package com.orqol.render;

import com.orqol.mixin.PreviewLayersAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Matrix4f;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Resource references and joint positions only. The current server pack supplies all of the meshes. */
final class CaptureNetModels {
	private static final String PET = "items/pet_preview/pet_";
	private static final String ICON = "custom/ui/entity_icons/";
	private static final String NET = "custom/misc_items/capture_net/";
	private static final Set<String> PET_SKINS = Set.of("frozen_pegasus", "corgi", "police_bulldog", "fat_cat", "origin_realms");
	private static final Set<String> YOUNG_PETS = Set.of("grizzly", "moobloom", "skyak", "phyg", "sheepuff",
		"pig", "dolphin", "panda", "sniffer", "penguin", "baby_ghast");
	private final Map<String, List<Part>> poses = new HashMap<>();
	private final Map<String, Identifier> pets = new HashMap<>();
	private final Map<String, Float> icons = new HashMap<>();
	private final Set<String> species = new HashSet<>();

	record Part(float model, Matrix4f transform) {}
	record Model(String vanilla, Identifier pet, List<Part> parts, boolean icon) {
		boolean assemble(Minecraft mc, ItemStackRenderState target) {
			var resolver = mc.getItemModelResolver();
			if (pet != null) {
				// These composites already have their own per-part transforms, including pivots.
				var stack = new ItemStack(Items.FIREWORK_STAR);
				stack.set(DataComponents.ITEM_MODEL, pet);
				resolver.updateForTopItem(target, stack, ItemDisplayContext.NONE, mc.level, null, 0);
				return !target.isEmpty();
			}
			var layers = (PreviewLayersAccessor) target;
			for (Part part : parts) {
				int from = layers.orqol$layerCount();
				var stack = TryOnModels.item(Items.FIREWORK_STAR, part.model);
				resolver.appendItemLayers(target, stack, ItemDisplayContext.NONE, mc.level, null, 0);
				if (from == layers.orqol$layerCount()) return false;
				for (int i = from; i < layers.orqol$layerCount(); i++)
					layers.orqol$layers()[i].setLocalTransform(part.transform);
			}
			return !target.isEmpty();
		}
	}

	CaptureNetModels(ResourceManager manager, Map<String, Float> stars) throws IOException {
		stars.forEach((path, model) -> {
			if (path.startsWith(ICON)) icons.put(path.substring(ICON.length()), model);
			if (path.startsWith(NET)) species.add(path.substring(NET.length()));
		});
		for (var id : manager.listResources("items/pet_preview", id -> id.getNamespace().equals("generated")
				&& id.getPath().startsWith(PET) && id.getPath().endsWith(".json")).keySet()) {
			String path = id.getPath().substring(0, id.getPath().length() - 5);
			pets.put(path.substring(PET.length()), id.withPath(path.substring("items/".length())));
		}
		// A partial rig is misleading. Drop the entire pose if any of its models disappeared.
		var missing = new HashSet<String>();
		var file = CaptureNetModels.class.getResourceAsStream("/assets/orqol/capture_poses.tsv");
		if (file == null) throw new IOException("Missing capture net poses");
		try (var in = new BufferedReader(new InputStreamReader(file, StandardCharsets.US_ASCII))) {
			String line;
			while ((line = in.readLine()) != null) {
				if (line.isBlank() || line.startsWith("#")) continue;
				String[] row = line.split("\t");
				Float model = stars.get("custom/" + row[1]);
				if (model == null) missing.add(row[0]);
				else poses.computeIfAbsent(row[0], ignored -> new ArrayList<>()).add(new Part(model, transform(row[2])));
			}
		}
		missing.forEach(poses::remove);
	}

	private static Matrix4f transform(String numbers) {
		String[] fields = numbers.split(" ");
		float[] v = {0,0,0, 0,0,0, 1,1,1, 0,0,0};
		for (int i = 0; i < fields.length; i++) v[i] = Float.parseFloat(fields[i]);
		float rad = (float) Math.PI / 180;
		// Layer-local transforms act on raw 0..1 vertices. The studio rigs use a centered 16px cube.
		return new Matrix4f().translation(.5f + v[0]/16, .5f + v[1]/16, .5f + v[2]/16)
			.rotateZYX(v[5]*rad, v[4]*rad, v[3]*rad).scale(v[6], v[7], v[8])
			.translate(-.5f - v[9]/16, -.5f - v[10]/16, -.5f - v[11]/16);
	}

	private static String season(String name) {
		return name.replaceFirst("^festive(?=_|$)", "christmas").replaceFirst("^spooky(?=_|$)", "halloween")
			.replaceFirst("^easter(?=_|$)", "spring");
	}

	Model find(CaptureNetContents mob) {
		String name = season(mob.species());
		String skin = season(mob.skin());
		if ((name.equals("sheepuff") || name.equals("tuff_golem")) && skin.isEmpty())
			skin = DyeColor.byId(mob.appearance().getIntOr("Color", 0)).getSerializedName();
		if (name.equals("christmas_allay") || (name.equals("allay") && skin.equals("christmas")))
			name = "christmas_vanilla_allay";
		if (name.equals("christmas_penguin"))
			name = skin.equals("macaroni") ? "christmas_macaroni_penguin" : "christmas_emperor_penguin";
		if (name.equals("penguin") && (skin.equals("emperor") || skin.equals("macaroni"))) name = skin + "_penguin";
		if (!skin.isEmpty() && poses.containsKey(skin + "_" + name)) name = skin + "_" + name;
		String pet = switch (name) {
			case "grizzly_bear" -> "grizzly";
			case "christmas_imp" -> "imp";
			case "emperor_penguin", "macaroni_penguin" -> "penguin";
			default -> name;
		};
		if (name.equals("macaroni_penguin")) skin = "macaroni";
		// Some /pets defaults (notably bears, pigs and dolphins) are juveniles.
		// Use the full-size world rig for adults, even if a pet has the same name.
		if (mob.baby() && poses.containsKey(name + "_baby")) return pose(name + "_baby");
		if (!mob.baby() && !skin.isEmpty() && poses.containsKey(name + "_" + skin)) return pose(name + "_" + skin);
		if (!mob.baby() && poses.containsKey(name)) return pose(name);
		if (species.contains(name) && !(PET_SKINS.contains(skin) && pets.containsKey(pet + "/" + skin))
				&& BuiltInRegistries.ENTITY_TYPE.containsKey(Identifier.withDefaultNamespace(name)))
			return new Model(name, null, null, false);
		if (mob.baby() && pets.containsKey(pet + "_baby/base")) pet += "_baby";
		Identifier id = pets.getOrDefault(pet + "/" + skin, pets.get(pet + "/base"));
		if (id != null && (mob.baby() || !YOUNG_PETS.contains(pet))) return new Model(null, id, null, false);
		if (poses.containsKey(name)) return pose(name);
		Float icon = icons.get(switch (name) {
			case "mistral", "mistral_devil" -> "iguano_mistral";
			case "poacher" -> "iguano_poacher";
			default -> name;
		});
		return icon == null ? null : new Model(null, null, List.of(new Part(icon, new Matrix4f())), true);
	}

	private Model pose(String name) {
		return new Model(null, null, poses.get(name), false);
	}
}
