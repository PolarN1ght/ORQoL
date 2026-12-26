package com.orqol.compat.jade;

import com.orqol.OrQol;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.crafting.BrowserItems;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** Read-only joins at the schematic boundary. Never register blocks, edit a world or publish a synthetic stack. */
public final class ProjectionMaterials {
	private ProjectionMaterials() {}
	public interface Ref {
		String id();
		Map<String, String> properties();
	}
	private static final String MARK = "orqol:projection";
	private record Model(Item carrier, int cmd) {}
	private record Row(String id, String name, Model icon, Map<BlockState,String> orientationKeys) {}
	private record Index(Map<BlockState, Row> states, Map<Map<String,String>,Row> props, Map<String,Row> ids,
			Map<Model,Row> inventory, Set<Model> ambiguous, Map<BlockState,BlockState> turns) {}
	private static final Index EMPTY = new Index(Map.of(), Map.of(), Map.of(), Map.of(), Set.of(), Map.of());
	private static volatile Index current = EMPTY;

	private static String stateKey(BlockState state) {
		return "minecraft:note_block[instrument="+state.getValue(NoteBlock.INSTRUMENT).getSerializedName()
			+",note="+state.getValue(NoteBlock.NOTE)+",powered="+state.getValue(NoteBlock.POWERED)+"]";
	}
	static void reload(NotePlacementIndex placements) {
		current = EMPTY;
		if (placements.size() == 0) return;
		try {
			Map<String, Model> preferred = new HashMap<>();
			Map<Model, Set<String>> owners = new HashMap<>();
			try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
					ProjectionMaterials.class.getResourceAsStream("/assets/orqol/rei_items.tsv")), StandardCharsets.UTF_8))) {
				for (String line; (line = reader.readLine()) != null;) {
					String[] fields = line.split("\t",-1);
					if (fields.length != 3) continue;
					Item item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(fields[1]));
					if (!placements.carriers().containsKey(item)) continue;
					int cmd;
					try { cmd = Integer.parseInt(fields[2]); } catch (NumberFormatException ignored) { continue; }
					var icon = new Model(item,cmd);
					String id = "originrealms:" + fields[0];
					owners.computeIfAbsent(icon,k -> new HashSet<>()).add(id);
					String path = placements.carriers().get(item).get(cmd);
					if (path != null && path.equals(placements.items().get(id))) preferred.put(id,icon);
				}
			}
			Map<String,Model> icons = new HashMap<>();
			for (Item item : List.of(Items.PAPER, Items.STICK, Items.FIREWORK_STAR)) {
				placements.carriers().getOrDefault(item,Map.of()).entrySet().stream().sorted(Map.Entry.comparingByKey())
					.forEach(e -> icons.putIfAbsent(e.getValue(),new Model(item,e.getKey())));
			}
			var byPath = new HashMap<String,Row>();
			var ids = new HashMap<String,Row>();
			var turns = new HashMap<BlockState,BlockState>();
			var states = new HashMap<BlockState,Row>();
			var props = new HashMap<Map<String,String>,Row>();
			// Only MapArt materials, and only when the active pack still agrees with
			// the exporter. Include the other placeable axes of each verified model.
			try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
					ProjectionMaterials.class.getResourceAsStream("/assets/orqol/mapart.tsv")), StandardCharsets.UTF_8))) {
				for (String line; (line=reader.readLine())!=null;) {
					var fields=line.split("\t",-1);
					String id=fields[0], path=placements.items().get(id);
					if (path==null) continue;
					var axes=placements.states().get(path);
					var icon=preferred.getOrDefault(id,icons.get(path));
					if (axes==null || icon==null || !fields[1].equals(stateKey(axes.get(Direction.UP)))) continue;
					var row=new Row(id,fields[2],icon,orientationKeys(axes));
					ids.put(id,row);
					byPath.put(path,row);
					for (var state:axes.values()) states.put(state,row);
					if (axes.size()==3 && axes.containsKey(Direction.NORTH) && axes.containsKey(Direction.EAST)) {
						var x=axes.get(Direction.EAST); var z=axes.get(Direction.NORTH);
						turns.put(x,z); turns.put(z,x);
					}
				}
			}
			states.forEach((state,row) -> {
				props.put(Map.of("instrument",state.getValue(NoteBlock.INSTRUMENT).getSerializedName(),
					"note",state.getValue(NoteBlock.NOTE).toString(),"powered",state.getValue(NoteBlock.POWERED).toString()),row);
			});
			var inventory = new HashMap<Model,Row>();
			var ambiguous = new HashSet<Model>();
			placements.carriers().forEach((carrier,table) -> table.forEach((cmd,path) -> {
				Model key = new Model(carrier,cmd);
				Row row = byPath.get(path);
				if (row==null) return;
				inventory.put(key,row);
				// Different crop qualities can use the same paper icon. Require an explicit ID there.
				if (owners.getOrDefault(key,Set.of()).stream().anyMatch(owner -> ids.get(owner)!=row))
					ambiguous.add(key);
			}));
			current = new Index(Map.copyOf(states),Map.copyOf(props),Map.copyOf(ids),Map.copyOf(inventory),
				Set.copyOf(ambiguous),Map.copyOf(turns));
			OrQol.LOGGER.info("[ORQoL] projection: {} states, {} item IDs, {} material rows, {} horizontal pairs",
				states.size(),ids.size(),byPath.size(),turns.size()/2);
		} catch (Exception error) {
			OrQol.LOGGER.warn("[ORQoL] projection index unavailable, keeping native schematic behavior",error);
		}
	}

	// A column has no positive/negative end. Only a full six-face model distinguishes them.
	// Index the actual pack states so rotations and mismatched client blocks use their own labels.
	static Map<BlockState,String> orientationKeys(Map<Direction,BlockState> faces) {
		boolean column = faces.size()==3 && faces.containsKey(Direction.UP)
			&& faces.containsKey(Direction.NORTH) && faces.containsKey(Direction.EAST);
		if (!column && faces.size()!=6) return Map.of();
		Map<BlockState,String> keys = new HashMap<>();
		faces.forEach((face,state) -> keys.put(state, "orqol.litematica." +
			(column ? "axis."+face.getAxis().getSerializedName() : "facing."+face.getSerializedName())));
		return Map.copyOf(keys);
	}

	public static boolean appendBlockInfo(BlockState state, List<String> lines) {
		Row row = row(state);
		if (row == null) return false;
		lines.add(row.name);
		String key = row.orientationKeys.get(state);
		if (key != null) lines.add(net.minecraft.ChatFormatting.AQUA + Component.translatable(key).getString());
		return true;
	}

	private static boolean active(Index index) { return index != EMPTY && BrowserItems.active(); }
	private static Row row(BlockState state) {
		var index = current;
		return state != null && state.is(Blocks.NOTE_BLOCK) && active(index) ? index.states.get(state) : null;
	}
	public static boolean mapped(BlockState state) { return row(state) != null; }
	public static String id(BlockState state) {
		var row=row(state);
		return row==null ? null : row.id;
	}
	public static String material(Object value) {
		Ref ref = (Ref)value;
		String id = ref.id();
		if (!"minecraft:note_block".equals(id)) return id;
		var index = current;
		Row row = active(index) ? index.props.get(ref.properties()) : null;
		return row == null ? id : row.id;
	}
	public static BlockState rotate(BlockState state,Rotation turn) {
		if (turn != Rotation.CLOCKWISE_90 && turn != Rotation.COUNTERCLOCKWISE_90) return state;
		var index = current;
		return state.is(Blocks.NOTE_BLOCK) && active(index) ? index.turns.getOrDefault(state,state) : state;
	}
	private static Row byId(String id) {
		var index = current;
		return id != null && id.startsWith("originrealms:") && active(index) ? index.ids.get(id) : null;
	}
	public static String name(String id) {
		var row = byId(id);
		return row == null ? null : row.name;
	}
	// Display copies contain no server action tags, inventory data or simulated Polymer payload.
	private static ItemStack display(Row row) {
		if (row == null) return ItemStack.EMPTY;
		var stack = new ItemStack(row.icon.carrier);
		stack.set(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(List.of((float)row.icon.cmd),List.of(),List.of(),List.of()));
		stack.set(DataComponents.CUSTOM_NAME,Component.literal(row.name));
		CompoundTag tag = new CompoundTag();
		tag.putString(MARK,row.id);
		stack.set(DataComponents.CUSTOM_DATA,CustomData.of(tag));
		return stack;
	}
	public static ItemStack icon(String id) { return display(byId(id)); }
	public static ItemStack icon(BlockState state) { return display(row(state)); }

	private static String marker(ItemStack stack) {
		var data = stack.get(DataComponents.CUSTOM_DATA);
		return data == null ? "" : data.copyTag().getStringOr(MARK,"");
	}
	private static Row identify(ItemStack stack,boolean displayAllowed) {
		Index index = current;
		if (stack == null || stack.isEmpty() || !active(index)) return null;
		if (stack.has(DataComponents.CUSTOM_DATA)) {
			String mark = marker(stack);
			if (!mark.isEmpty()) return displayAllowed ? index.ids.get(mark) : null;
		}
		String id = CustomBlockItemPredictor.polymerId(stack);
		var model = stack.get(DataComponents.ITEM_MODEL);
		if (id == null && model != null && model.getNamespace().equals("originrealms")) id = model.toString();
		Row explicit = id == null ? null : index.ids.get(id);
		if (id != null && explicit == null) return null;
		var data = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		if (data == null) return model != null && model.toString().equals(id) ? explicit : null;
		Float n = data.getFloat(0);
		if (n == null || !Float.isFinite(n) || n != n.intValue()) return null;
		var key = new Model(stack.getItem(),n.intValue());
		if (explicit==null && index.ambiguous.contains(key)) return null;
		Row found = index.inventory.get(key);
		return explicit == null || explicit == found ? found : null;
	}
	public static String stockId(ItemStack stack) {
		var row = identify(stack,false);
		return row == null ? null : row.id;
	}
	public static ItemStack key(ItemStack stack) { return display(identify(stack,true)); }
	// ItemType.equals only consults the left operand's checkNBT flag. A plain carrier
	// must also opt in, otherwise it can swallow a custom stack in the same hash bucket.
	public static boolean compareComponents(ItemStack stack) {
		return stack!=null && !stack.isEmpty() &&
			(stack.is(Items.PAPER) || stack.is(Items.STICK) || stack.is(Items.FIREWORK_STAR)) && active(current);
	}

	public static String label(BlockState state) {
		Row row = row(state);
		return row == null ? "" : row.name;
	}
	// Placement is stricter than counting: require a real Polymer item, not an icon or a bare model.
	public static boolean matches(ItemStack stack,BlockState state) {
		return matches(stack,id(state));
	}
	public static boolean matches(ItemStack stack,String id) {
		var row = byId(id);
		return row != null && stack != null && !stack.isEmpty() && CustomBlockItemPredictor.isPlaceableProxy(stack)
			&& CustomBlockItemPredictor.polymerId(stack) != null && row == identify(stack,false);
	}
	public static boolean synthetic(ItemStack stack) { return stack != null && !stack.isEmpty() && !marker(stack).isEmpty(); }
}
