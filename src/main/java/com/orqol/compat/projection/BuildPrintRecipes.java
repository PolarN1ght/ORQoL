package com.orqol.compat.projection;

import com.orqol.OrQol;
import com.orqol.compat.jade.ProjectionMaterials;
import java.util.*;
import java.util.function.Function;
import net.minecraft.world.item.ItemStack;

/** A per-list recipe lookup. Let BuildPrint do batch rounding, shared intermediates
 * and credit for finished items, with the same ingredient IDs at every stage. */
public final class BuildPrintRecipes {
	private BuildPrintRecipes() {}
	public interface View {
		Function<String,Object> orqol$lookup(Function<String,Object> original);
	}
	public interface Bill {
		Map<String,Integer> orqol$required();
	}

	/** One HUD refresh, never shared across builds, layers or players. */
	public static final class Gather implements Function<String,Object> {
		public final Map<String,Integer> required;
		private final Function<String,Object> lookup;
		public Map<String,Long> credit=Map.of();
		public Map<String,Long> combined=Map.of();

		public Gather(Map<String,Integer> required,Function<String,Object> lookup) {
			this.required=required;
			this.lookup=lookup;
		}
		@Override public Object apply(String id) { return lookup.apply(id); }
	}
	private static final Map<String,Object> STEPS=load();

	// Optional host records are constructed once, never per row or frame.
	private static Map<String,Object> load() {
		try {
			String base="com.buildprint.schematic.compare.RawMaterials$";
			Class<?> via=Class.forName(base+"Via");
			var part=Class.forName(base+"Part").getConstructor(String.class,int.class);
			var step=Class.forName(base+"Step").getConstructor(String.class,int.class,int.class,via,String.class,List.class);
			Map<String,Object> steps=new HashMap<>();
			for (var entry:ProjectionRecipes.products().entrySet()) {
				var r=entry.getValue();
				var ingredients=r.inputs().entrySet().iterator();
				var first=ingredients.next();
				var others=new ArrayList<>();
				while (ingredients.hasNext()) {
					var p=ingredients.next();
					others.add(part.newInstance(p.getKey(),p.getValue()));
				}
				String kind=switch(r.method()) {
					case "切石机" -> "STONECUTTER";
					case "熔炉" -> "SMELTING";
					default -> "CRAFTING";
				};
				// The host has no dedicated enum for stripping and water conversions.
				String source=switch(r.method()) {
					case "斧头去皮","水瓶浇土","遇水硬化" -> r.method();
					default -> null;
				};
				steps.put(entry.getKey(),step.newInstance(first.getKey(),first.getValue(),r.output(),
					via.getField(kind).get(null),source,others));
			}
			return Map.copyOf(steps);
		} catch (Exception | LinkageError ex) {
			OrQol.LOGGER.warn("[ORQoL] MapArt raw recipes unavailable, using BuildPrint defaults",ex);
			return Map.of();
		}
	}
	public static boolean active() {
		return ProjectionMaterials.available() && BuildPrintOptions.blocks();
	}

	public static Function<String,Object> select(Map<String,?> required,Function<String,Object> original) {
		if (!active() || STEPS.isEmpty() || required.keySet().stream().noneMatch(id -> ProjectionMaterials.name(id)!=null)) return original;
		// An explicit source ends the chain, even when the server also sends
		// vanilla recipes whose ingredients have been reduced to carrier items.
		return id -> {
			if (ProjectionRecipes.source(id)) return null;
			Object step=STEPS.get(id);
			return step!=null ? step : original.apply(id);
		};
	}

	public static String name(String id) { return ProjectionRecipes.name(id); }
	public static ItemStack icon(String id) { return ProjectionRecipes.icon(id); }
	public static String stock(ItemStack stack) { return active() ? ProjectionRecipes.stock(stack) : null; }
}
