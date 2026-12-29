package com.orqol.compat.projection;

import com.google.gson.Gson;
import com.orqol.OrQol;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.compat.jade.ProjectionMaterials;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/** The generator's audited recipes and inventory identities, independent of either host. */
public final class ProjectionRecipes {
	private ProjectionRecipes() {}
	public record Recipe(String method,int output,Map<String,Integer> inputs) {}
	private record Supply(String name,String carrier,int cmd,boolean uniqueModel) {}
	private record Model(String carrier,int cmd) {}
	private record Graph(Map<String,Recipe> products,Set<String> sources,Map<String,Supply> supplies) {}
	private static final Graph GRAPH=load();
	private static final Map<Model,String> MODELS=models();

	private static Graph load() {
		try (var stream=Objects.requireNonNull(ProjectionRecipes.class.getResourceAsStream("/assets/orqol/mapart-recipes.json"));
				var input=new InputStreamReader(stream,StandardCharsets.UTF_8)) {
			var graph=new Gson().fromJson(input,Graph.class);
			graph.products.replaceAll((id,r)->new Recipe(r.method,r.output,Collections.unmodifiableMap(r.inputs)));
			return new Graph(Map.copyOf(graph.products),Set.copyOf(graph.sources),Map.copyOf(graph.supplies));
		} catch (Exception ex) {
			OrQol.LOGGER.warn("[ORQoL] MapArt raw recipes unavailable, keeping native material lists",ex);
			return new Graph(Map.of(),Set.of(),Map.of());
		}
	}

	private static Map<Model,String> models() {
		Map<Model,String> models=new HashMap<>();
		GRAPH.supplies.forEach((id,s) -> {
			if (s.uniqueModel) models.put(new Model(s.carrier,s.cmd),id);
		});
		return Map.copyOf(models);
	}
	static Map<String,Recipe> products() { return GRAPH.products; }
	static boolean source(String id) { return GRAPH.sources.contains(id); }
	static boolean known(String id) { return source(id) || GRAPH.products.containsKey(id); }
	private static Supply supply(String id) {
		return id!=null && id.startsWith("originrealms:") && ProjectionMaterials.available() ? GRAPH.supplies.get(id) : null;
	}
	public static String name(String id) {
		var s=supply(id);
		return s!=null ? s.name : ProjectionMaterials.name(id);
	}
	public static ItemStack icon(String id) {
		var s=supply(id);
		if (s==null) return ProjectionMaterials.icon(id);
		var item=BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(s.carrier));
		return item==null || item==Items.AIR ? ItemStack.EMPTY : ProjectionMaterials.ingredientIcon(id,s.name,item,s.cmd);
	}

	/** Null delegates to the host. Empty means an unrelated proxy, never plain
	 * paper/sticks, a real ingredient or a movable synthetic icon. */
	public static String stock(ItemStack stack) {
		if (stack==null || stack.isEmpty() || !ProjectionMaterials.available()) return null;
		String block=ProjectionMaterials.stockId(stack);
		if (block!=null) return block;
		if (ProjectionMaterials.synthetic(stack)) return "";
		String id=CustomBlockItemPredictor.polymerId(stack);
		var model=stack.get(DataComponents.ITEM_MODEL);
		if (id==null && model!=null && model.getNamespace().equals("originrealms")) id=model.toString();
		var data=stack.get(DataComponents.CUSTOM_MODEL_DATA);
		// A container snapshot may omit Polymer data. Never infer a supply from
		// a plain item, a shared model or a model contradicting an explicit ID.
		if (id==null) {
			Float cmd=data==null ? null : data.getFloat(0);
			if (cmd==null || !Float.isFinite(cmd) || cmd!=cmd.intValue()) return null;
			var key=BuiltInRegistries.ITEM.getKey(stack.getItem());
			return "minecraft".equals(key.getNamespace()) ? MODELS.get(new Model(key.getPath(),cmd.intValue())) : null;
		}
		if (!id.startsWith("originrealms:")) return null;
		var s=GRAPH.supplies.get(id);
		if (s==null || !stack.is(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(s.carrier)))) return "";
		if (data==null) return s.cmd==0 || (model!=null && id.equals(model.toString())) ? id : "";
		return Objects.equals(data.getFloat(0),(float)s.cmd) ? id : "";
	}

	static String unstripped(String id) {
		if (id==null || !id.contains(":stripped_")) return null;
		var rule=ProjectionRecipes.products().get(id);
		if (rule!=null && rule.method().equals("斧头去皮") && rule.output()==1 && rule.inputs().size()==1)
			return rule.inputs().keySet().iterator().next();
		// Vanilla also strips the assembled bark block, hyphae or bamboo block
		// directly. Do not apply this name convention to custom server items.
		if (id.startsWith("minecraft:stripped_") && (id.endsWith("_wood") || id.endsWith("_hyphae")
				|| id.equals("minecraft:stripped_bamboo_block"))) {
			String raw=id.replace(":stripped_",":");
			if (ProjectionRecipes.known(raw)) return raw;
		}
		return null;
	}

	static String itemId(ItemStack stack) {
		if (stack.isEmpty() || ProjectionMaterials.synthetic(stack)) return "";
		String known=ProjectionRecipes.stock(stack);
		if (known!=null) return known;
		String vanilla=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
		String actual=CustomBlockItemPredictor.polymerId(stack);
		if (actual!=null && !actual.equals(vanilla) || stack.has(DataComponents.CUSTOM_MODEL_DATA)) return "";
		var model=stack.get(DataComponents.ITEM_MODEL);
		return model==null || model.toString().equals(vanilla) ? vanilla : "";
	}

	static String usableStock(ItemStack stack) {
		if (stack.isEmpty() || stack.has(DataComponents.CUSTOM_NAME) || stack.isEnchanted()
				|| stack.has(DataComponents.CONTAINER_LOOT) || stack.has(DataComponents.BLOCK_ENTITY_DATA)
				|| stack.getItem() instanceof BlockItem block && block.getBlock() instanceof ShulkerBoxBlock) return "";
		// In 26.3 even a freshly crafted furnace has an empty CONTAINER component.
		// Accept only default empty containers covered by the map-art recipe graph.
		var contents=stack.get(DataComponents.CONTAINER);
		if (contents!=null) {
			if (!ItemContainerContents.EMPTY.equals(contents)
					|| !ItemContainerContents.EMPTY.equals(stack.getPrototype().get(DataComponents.CONTAINER))) return "";
			String id=itemId(stack);
			return ProjectionRecipes.known(id) ? id : "";
		}
		return itemId(stack);
	}
}
