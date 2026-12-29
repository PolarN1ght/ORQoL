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
	private record RefKey(String block, Map<String,String> props) {}
	private record Index(Map<BlockState, Row> states, Map<RefKey,Row> props, Map<String,Row> ids,
			Map<Model,Row> inventory, Set<Model> ambiguous, Map<BlockState,BlockState> turns, Map<BlockState,Direction> fronts, NotePlacementIndex placements) {}
	private static final Index EMPTY = new Index(Map.of(), Map.of(), Map.of(), Map.of(), Set.of(), Map.of(), Map.of(), NotePlacementIndex.EMPTY);
	private static volatile Index current = EMPTY;

	private static String stateKey(BlockState state) {
		return "minecraft:note_block[instrument="+state.getValue(NoteBlock.INSTRUMENT).getSerializedName()
			+",note="+state.getValue(NoteBlock.NOTE)+",powered="+state.getValue(NoteBlock.POWERED)+"]";
	}
	static void reload(NotePlacementIndex placements, net.minecraft.server.packs.resources.ResourceManager manager) {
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
			var fronts = new HashMap<BlockState,Direction>();
			var states = new HashMap<BlockState,Row>();
			var props = new HashMap<RefKey,Row>();
			// The generator's exported states remain pinned. Additional building materials are
			// resolved from the active pack, never by translating or comparing the visible label.
			Map<String,String[]> palette = new LinkedHashMap<>();
			try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
					ProjectionMaterials.class.getResourceAsStream("/assets/orqol/mapart.tsv")), StandardCharsets.UTF_8))) {
				for (String line; (line=reader.readLine())!=null;) {
					var fields=line.split("\t",-1);
					palette.put(fields[0], fields);
				}
			}
			var ordered = new ArrayList<>(placements.items().keySet());
			ordered.sort(Comparator.comparing((String id) -> !palette.containsKey(id)).thenComparing(id -> id));
			for (String id : ordered) {
				String path=placements.items().get(id);
				var axes=placements.states().get(path);
				var icon=preferred.getOrDefault(id,icons.get(path));
				if (axes==null || icon==null) continue;
				var up=axes.getOrDefault(Direction.UP,axes.get(Direction.NORTH));
				if (up==null) continue;
				var fields=palette.get(id);
				if (fields==null && up.is(Blocks.NOTE_BLOCK)) {
					var model=Identifier.parse(path);
					if (manager.getResource(Identifier.fromNamespaceAndPath(model.getNamespace(),"models/"+model.getPath()+".json")).isEmpty()) continue;
				}
				if (fields!=null && (!up.is(Blocks.NOTE_BLOCK) || !fields[1].equals(stateKey(up)))) continue;
				if (byPath.containsKey(path)) {
					// Several qualities of a basket produce the same block.
					ids.put(id,byPath.get(path));
					continue;
				}
				String name=fields!=null ? fields[2] : JadeBlockNames.find(up);
				if (name==null && id.equals("originrealms:red_mushroom_block")) name="红色蘑菇方块";
				if (name==null && id.equals("originrealms:brown_mushroom_block")) name="棕色蘑菇方块";
				if (name==null) name=id.substring("originrealms:".length()).replace('_',' ');
				var row=new Row(id,name,icon,orientationKeys(axes));
				ids.put(id,row);
				byPath.put(path,row);
				for (var state:axes.values()) states.put(state,row);
				if (axes.size()==3 && axes.containsKey(Direction.NORTH) && axes.containsKey(Direction.EAST)) {
					var x=axes.get(Direction.EAST); var z=axes.get(Direction.NORTH);
					turns.put(x,z); turns.put(z,x);
				} else if (axes.size()==6 || axes.size()==4 && !axes.containsKey(Direction.UP) && !axes.containsKey(Direction.DOWN)) {
					for (Direction d : Direction.Plane.HORIZONTAL) {
						turns.put(axes.get(d),axes.get(d.getClockWise()));
						fronts.put(axes.get(d),d);
					}
				}
			}
			states.forEach((state,row) -> {
				var id=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
				if (state.is(Blocks.NOTE_BLOCK)) {
					props.put(new RefKey(id,Map.of("instrument",state.getValue(NoteBlock.INSTRUMENT).getSerializedName(),
						"note",state.getValue(NoteBlock.NOTE).toString(),"powered",state.getValue(NoteBlock.POWERED).toString())),row);
				} else {
					var distance=state.getValue(LeavesBlock.DISTANCE).toString();
					var persistent=state.getValue(LeavesBlock.PERSISTENT).toString();
					props.put(new RefKey(id,Map.of("distance",distance,"persistent",persistent,"waterlogged","false")),row);
					props.put(new RefKey(id,Map.of("distance",distance,"persistent",persistent)),row);
				}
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
				Set.copyOf(ambiguous),Map.copyOf(turns),Map.copyOf(fronts),placements);
			OrQol.LOGGER.info("[ORQoL] projection: {} states, {} item IDs, {} material rows, {} rotating states",
				states.size(),ids.size(),byPath.size(),turns.size());
		} catch (Exception error) {
			OrQol.LOGGER.warn("[ORQoL] projection index unavailable, keeping native schematic behavior",error);
		}
	}

	// A column has no positive/negative end. Front-facing blocks distinguish them.
	// Index the actual pack states so rotations and mismatched client blocks use their own labels.
	static Map<BlockState,String> orientationKeys(Map<Direction,BlockState> faces) {
		boolean column = faces.size()==3 && faces.containsKey(Direction.UP)
			&& faces.containsKey(Direction.NORTH) && faces.containsKey(Direction.EAST);
		boolean horizontal = faces.size()==4 && !faces.containsKey(Direction.UP) && !faces.containsKey(Direction.DOWN);
		if (!column && !horizontal && faces.size()!=6) return Map.of();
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
	public static boolean available() { return active(current); }
	private static Row row(BlockState state) {
		var index = current;
		return state != null && (state.is(Blocks.NOTE_BLOCK) || state.getBlock() instanceof LeavesBlock) && active(index) ? index.states.get(state) : null;
	}
	public static boolean mapped(BlockState state) { return row(state) != null; }
	public static boolean oriented(BlockState state) {
		var row=row(state);
		return row!=null && row.orientationKeys.containsKey(state);
	}
	// Known custom visuals without a matching inventory state (e.g. powered machines and transitions).
	// A vanilla click here would put the wrong item in the world.
	public static boolean previewOnly(BlockState state) {
		if (state==null || !state.is(Blocks.NOTE_BLOCK) && !(state.getBlock() instanceof LeavesBlock)) return false;
		var index=current;
		if (!active(index) || index.states.containsKey(state)) return false;
		return state.is(Blocks.NOTE_BLOCK) ? JadeBlockNames.noteModel(state)!=null : JadeBlockNames.find(state)!=null;
	}
	public static BlockState mirror(BlockState state,Mirror mirror) {
		if (mirror==Mirror.NONE) return state;
		var index=current;
		var facing=index.fronts.get(state);
		if (facing==null || !active(index)) return state;
		return mirror.mirror(facing)==facing ? state : index.turns.get(index.turns.get(state));
	}
	public static String id(BlockState state) {
		var row=row(state);
		return row==null ? null : row.id;
	}
	/** Resolve a paired log through this pack's axis states, never by note number. */
	public static BlockState sameAxis(BlockState target,String source) {
		var index=current;
		if (target==null || source==null || !active(index)) return null;
		var desired=index.states.get(target);
		var raw=index.ids.get(source);
		if (desired==null || raw==null || desired.orientationKeys.size()!=3 || raw.orientationKeys.size()!=3) return null;
		String axis=desired.orientationKeys.get(target);
		for (var entry:raw.orientationKeys.entrySet())
			if (entry.getValue().equals(axis) && index.states.get(entry.getKey())==raw) return entry.getKey();
		return null;
	}
	public static String material(Object value) {
		Ref ref = (Ref)value;
		String id = ref.id();
		if (!"minecraft:note_block".equals(id) && !id.endsWith("_leaves")) return id;
		var index = current;
		Row row = active(index) ? index.props.get(new RefKey(id,ref.properties())) : null;
		return row == null ? id : row.id;
	}
	public static BlockState rotate(BlockState state,Rotation turn) {
		if (turn == Rotation.NONE) return state;
		var index = current;
		if (!index.turns.containsKey(state) || !active(index)) return state;
		int steps = turn == Rotation.CLOCKWISE_90 ? 1 : turn == Rotation.CLOCKWISE_180 ? 2 : 3;
		for (int i=0;i<steps;i++) state=index.turns.get(state);
		return state;
	}
	public static BlockState placementState(ItemStack stack,String id,Direction face) {
		var index=current;
		return active(index) ? index.placements.resolve(stack,id,face) : null;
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
		if (row.icon.cmd!=0) stack.set(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(List.of((float)row.icon.cmd),List.of(),List.of(),List.of()));
		stack.set(DataComponents.CUSTOM_NAME,Component.literal(row.name));
		CompoundTag tag = new CompoundTag();
		tag.putString(MARK,row.id);
		stack.set(DataComponents.CUSTOM_DATA,CustomData.of(tag));
		return stack;
	}
	public static ItemStack icon(String id) { return display(byId(id)); }
	public static ItemStack icon(BlockState state) { return display(row(state)); }
	// A recipe ingredient can have an icon without being in the placement index.
	public static ItemStack ingredientIcon(String id,String name,Item item,int model) {
		return display(new Row(id,name,new Model(item,model),Map.of()));
	}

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
	public static String displayId(ItemStack stack) {
		var row = identify(stack,true);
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
