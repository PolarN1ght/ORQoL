package com.orqol.compat.projection;

import com.google.common.collect.ImmutableList;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.orqol.compat.jade.ProjectionMaterials;
import java.util.*;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Export by material ID before Litematica discards components in ItemStack.typeHolder(). */
public final class LitematicaRecipes {
	private LitematicaRecipes() {}

	// loadPerDimensionData() clears DataManager.materialList directly. The
	// already registered HUD still holds the old list and refreshes inventory.
	// Reconnect that list only if the user actually had its HUD switched on.
	private static Class<?> manager() throws ClassNotFoundException {
		return Class.forName("fi.dy.masa.litematica.data.DataManager");
	}
	private static boolean showing(Object list) throws ReflectiveOperationException {
		var hud=list.getClass().getMethod("getHudRenderer").invoke(list);
		return (boolean)hud.getClass().getMethod("getShouldRenderCustom").invoke(hud);
	}
	public static Object activeHud() {
		if (!com.orqol.crafting.BrowserItems.active() || !LitematicaOptions.blocks()) return null;
		try {
			var list=manager().getMethod("getMaterialList").invoke(null);
			return list!=null && showing(list)?list:null;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			com.orqol.OrQol.LOGGER.warn("[ORQoL] Litematica material HUD unavailable",e);
			return null;
		}
	}
	public static void restoreHud(Object active) {
		try {
			var host=manager();
			var get=host.getMethod("getMaterialList");
			if (get.invoke(null)==null && showing(active))
				host.getMethod("setMaterialList",get.getReturnType()).invoke(null,active);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			com.orqol.OrQol.LOGGER.warn("[ORQoL] Keeping native Litematica material list",e);
		}
	}

	public interface Entry {
		ItemStack getStack();
		int getCountTotal();
		int getCountMissing();
		int getCountAvailable();
	}

	public interface Bill {
		ImmutableList<?> getMaterialsAll();
		int getMultiplier();
		Set<?> orqol$ignored();
	}

	public interface Cache {
		void orqol$report(Report report);
	}

	// The ingredient catalogue also uses bread and apple. A plain carrier must
	// compare components too, regardless of which stack was added to the map first.
	public static boolean compare(ItemStack stack) {
		return ProjectionMaterials.compareComponents(stack) ||
			(stack!=null && !stack.isEmpty() && (stack.is(Items.BREAD) || stack.is(Items.APPLE))
				&& ProjectionMaterials.available());
	}

	public static ItemStack key(ItemStack stack) {
		if (ProjectionMaterials.synthetic(stack)) return stack;
		String id=ProjectionRecipes.stock(stack);
		return id==null || id.isEmpty() ? ItemStack.EMPTY : ProjectionRecipes.icon(id);
	}

	private static String id(Object entry) {
		ItemStack stack=((Entry)entry).getStack();
		String custom=ProjectionMaterials.displayId(stack);
		if (custom!=null) return custom;
		if (ProjectionMaterials.synthetic(stack)) return "";
		return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
	}

	/** Use Litematica's own update so the same inventory, shulkers, bundles and
	 * optional ender cache are read once. Probe rows never touch the live GUI. */
	private static Map<String,Long> inventory(Collection<String> ids) {
		Map<String,Long> counts=new HashMap<>();
		Player player=Minecraft.getInstance().player;
		if (player==null) return counts;
		try {
			String pkg="fi.dy.masa.litematica.materials.";
			var create=Class.forName(pkg+"MaterialListEntry")
				.getConstructor(ItemStack.class,int.class,int.class,int.class,int.class);
			var update=Class.forName(pkg+"MaterialListUtils").getMethod("updateAvailableCounts",List.class,Player.class);
			Map<String,Entry> probes=new LinkedHashMap<>();
			for (String id:ids) {
				var stack=id.startsWith("originrealms:") ? ProjectionRecipes.icon(id) :
					new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(id)));
				if (!stack.isEmpty()) probes.put(id,(Entry)create.newInstance(stack,1,1,0,0));
			}
			update.invoke(null,new ArrayList<>(probes.values()),player);
			probes.forEach((id,e)->counts.put(id,(long)e.getCountAvailable()));
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException("Could not read Litematica inventory",e);
		}
		return counts;
	}

	public static Report prepare(Bill bill,boolean missing) {
		if (!LitematicaOptions.blocks() || !ProjectionMaterials.available()) return null;
		var all=bill.getMaterialsAll();
		if (all.stream().map(LitematicaRecipes::id).noneMatch(item ->
				ProjectionMaterials.name(item)!=null && ProjectionRecipes.known(item))) return null;
		var needs=new TreeMap<String,Long>();
		int copies=Math.max(1,bill.getMultiplier());
		Set<?> ignored=missing ? bill.orqol$ignored() : null;
		for (Object row:all) {
			if (ignored!=null && ignored.contains(row)) continue;
			String material=id(row);
			if (!ProjectionRecipes.known(material)) continue;
			Entry e=(Entry)row;
			// The host has already multiplied multi-item blocks by their stack size.
			long amount=missing && copies==1 ? e.getCountMissing() : (long)copies*e.getCountTotal();
			if (amount>0) needs.merge(material,amount,Math::addExact);
		}
		return calculate(needs,missing ? LitematicaRecipes::inventory : ids->Map.of());
	}

	private static void visit(String id,Set<String> order) {
		if (order.contains(id)) return;
		var recipe=ProjectionRecipes.products().get(id);
		if (recipe!=null) recipe.inputs().keySet().forEach(input->visit(input,order));
		order.add(id);
	}

	// The generated graph is acyclic. Process all consumers before an ingredient:
	// aggregate direct demand and shared intermediates, debit stock once, then round.
	static Report calculate(Map<String,Long> needs,Function<Collection<String>,Map<String,Long>> inventory) {
		var order=new LinkedHashSet<String>();
		needs.keySet().forEach(item->visit(item,order));
		var stock=inventory.apply(order);
		var amounts=new HashMap<>(needs);
		var nodes=new LinkedHashMap<String,Node>();
		for (String item:order.reversed()) {
			long wanted=amounts.getOrDefault(item,0L);
			if (wanted<=0) continue;
			long used=Math.min(wanted,stock.getOrDefault(item,0L));
			long net=wanted-used;
			if (net==0) continue;
			var recipe=ProjectionRecipes.products().get(item);
			long batches=recipe==null ? 0 : Math.ceilDiv(net,recipe.output());
			nodes.put(item,new Node(item,net,used,Math.max(0,needs.getOrDefault(item,0L)-used),recipe,batches));
			if (recipe!=null) recipe.inputs().forEach((ingredient,n)->
				amounts.merge(ingredient,Math.multiplyExact(batches,n),Math::addExact));
		}
		return new Report(nodes);
	}

	private record Node(String item,long net,long used,long direct,ProjectionRecipes.Recipe recipe,long batches) {
		String type() {
			return switch (recipe.method()) {
				case "切石机" -> "stonecutter";
				case "熔炉" -> "furnace";
				case "无序合成" -> "shapeless";
				case "有序合成" -> "shaped";
				default -> "unknown"; // Stripping and water conversions have no recipe book type.
			};
		}
		JsonObject detail() {
			var row=itemCount("Item",item,"Count",net);
			row.addProperty("FromStock",used);
			row.addProperty("DirectDemand",direct);
			if (recipe!=null) {
				var info=itemCount("Item",item,"Count",net);
				info.addProperty("Type",type().toUpperCase(Locale.ROOT));
				var rule=new JsonObject();
				rule.addProperty("Method",recipe.method());
				rule.addProperty("Batches",batches);
				rule.addProperty("OutputPerBatch",recipe.output());
				var inputs=new JsonArray();
				recipe.inputs().forEach((id,n)->inputs.add(itemCount("Item",id,"Count",Math.multiplyExact(batches,n))));
				rule.add("Requirements",inputs);
				var recipes=new JsonArray();
				recipes.add(rule);
				info.add("Recipes",recipes);
				row.add(switch (type()) {
					case "stonecutter" -> "StonecutterMaterials";
					case "furnace" -> "FurnaceMaterials";
					default -> "CraftingMaterials";
				},info);
			}
			return row;
		}
		JsonObject step() {
			var step=itemCount("StepItem",item,"StepCount",net);
			step.addProperty("RecipeType",type());
			step.addProperty("RecipeCategory",recipe.method());
			// The server has not assigned a recipe book network ID to this rule.
			step.addProperty("RecipeId",-1);
			step.addProperty("Batches",batches);
			step.addProperty("OutputPerBatch",recipe.output());
			return step;
		}
	}

	private static JsonObject itemCount(String key,String id,String quantity,long count) {
		var obj=new JsonObject();
		obj.addProperty(key,id);
		obj.addProperty(quantity,count);
		String name=ProjectionRecipes.name(id);
		if (name!=null) obj.addProperty(key+"Name",name);
		return obj;
	}

	public static final class Report {
		private final LinkedHashMap<String,Node> nodes;
		private Report(LinkedHashMap<String,Node> nodes) { this.nodes=nodes; }

		public ImmutableList<?> remaining(List<?> rows) {
			return rows.stream().filter(row->!ProjectionRecipes.known(id(row))).collect(ImmutableList.toImmutableList());
		}

		public JsonElement details(JsonElement nativeRows) {
			var rows=nativeRows.getAsJsonArray();
			nodes.values().forEach(node->rows.add(node.detail()));
			return rows;
		}

		// The flat file shows batch steps in crafting order. The simplified file
		// merges with any host-only recipes that share a raw ingredient.
		public JsonElement raw(JsonElement nativeRows,boolean simplified) {
			var rows=nativeRows.getAsJsonArray();
			var existing=new HashMap<String,JsonObject>();
			if (simplified) for (JsonElement element:rows) {
				var row=element.getAsJsonObject();
				existing.put(row.get("RawItem").getAsString(),row);
			}
			for (Node raw:nodes.values()) {
				if (raw.recipe!=null) continue;
				var row=existing.get(raw.item);
				if (row==null) {
					row=itemCount("RawItem",raw.item,"TotalEstimate",raw.net);
					row.add("Steps",new JsonArray());
					row.add("Results",new JsonArray());
					rows.add(row);
				} else row.addProperty("TotalEstimate",Math.addExact(row.get("TotalEstimate").getAsLong(),raw.net));
				var results=row.getAsJsonArray("Results");
				var steps=row.getAsJsonArray("Steps");
				var reachable=new HashSet<String>();
				reachable.add(raw.item);
				for (Node node:nodes.reversed().values()) {
					if (node.recipe!=null && node.recipe.inputs().keySet().stream().anyMatch(reachable::contains)) {
						reachable.add(node.item);
						if (!simplified) steps.add(node.step());
					}
					if (node.direct>0 && reachable.contains(node.item))
						results.add(itemCount("ResultItem",node.item,"ResultTotal",node.direct));
				}
			}
			return rows;
		}
	}
}
