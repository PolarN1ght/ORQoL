package com.orqol;

import com.orqol.blocks.CustomBlockRules;
import com.orqol.blocks.OrqolBlockRegistry;
import com.orqol.blocks.CustomBlockRules.Family;
import com.orqol.client.BlockPlacePredictor;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.client.MiningFeedback;
import com.orqol.blocks.MiningMaterials;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;

/** Headless check that the Origin Realms custom block matching works; run with {@code gradle blocksTest}. */
public final class BlocksSelfTest {
	private static int failures;

	public static void main(String[] args) {
		SharedConstants.tryDetectVersion();
		net.minecraft.server.Bootstrap.bootStrap();
		OrqolBlockRegistry.bootstrap();

		BlockState plantBox = Blocks.NOTE_BLOCK.defaultBlockState()
			.setValue(net.minecraft.world.level.block.NoteBlock.INSTRUMENT, NoteBlockInstrument.BANJO)
			.setValue(net.minecraft.world.level.block.NoteBlock.NOTE, 12)
			.setValue(net.minecraft.world.level.block.NoteBlock.POWERED, false);
		expectPresent("plant box state matches", OrqolBlockRegistry.find(plantBox));
		expectTrue("plant box is intractable",
			OrqolBlockRegistry.find(plantBox).map(OrqolBlockRegistry.CustomBlock::intractable).orElse(false));

		expectEmpty("default note block is not a custom block",
			OrqolBlockRegistry.find(Blocks.NOTE_BLOCK.defaultBlockState()));

		BlockState otherNote = Blocks.NOTE_BLOCK.defaultBlockState()
			.setValue(net.minecraft.world.level.block.NoteBlock.INSTRUMENT, NoteBlockInstrument.HARP)
			.setValue(net.minecraft.world.level.block.NoteBlock.NOTE, 3);
		expectEmpty("other note block state is not a custom block", OrqolBlockRegistry.find(otherNote));

		expectTrue("no pack: pristine and tuned notes both stay vanilla",
			CustomBlockRules.family(otherNote) == Family.VANILLA
				&& CustomBlockRules.family(Blocks.NOTE_BLOCK.defaultBlockState()) == Family.VANILLA);
		expectTrue("gravel and tripwire untouched", CustomBlockRules.family(Blocks.SUSPICIOUS_GRAVEL.defaultBlockState()) == Family.VANILLA
			&& CustomBlockRules.family(Blocks.TRIPWIRE.defaultBlockState()) == Family.VANILLA);
		String prefix = "originrealms:block/misc_blocks/";
		expectTrue("log", CustomBlockRules.family(prefix + "wood/maple/maple_log_1") == Family.WOOD);
		expectTrue("slate", CustomBlockRules.family(prefix + "earth/slate") == Family.STONE);
		expectTrue("grimrock", CustomBlockRules.family(prefix + "earth/grimrock/grimrock") == Family.STONE);
		expectTrue("custom ores", CustomBlockRules.family("originrealms:block/minerals/ruby/ruby_ore") == Family.STONE);
		for (String id : new String[]{"fishing_barrel/fishing_barrel", "farming/plant_box", "salvaging_table", "forge/forge", "new_station"}) {
			expectTrue("server interaction " + id, !CustomBlockRules.family(prefix + id).building());
		}
		expectTrue("vanilla model", CustomBlockRules.family("block/note_block") == Family.VANILLA);
		expectTrue("strip matching orientation", (prefix + "wood/maple/stripped_maple_log_1").equals(
			CustomBlockRules.strippedModel(prefix + "wood/maple/maple_log_1")));
		for (String name : new String[]{"stripped_maple_log", "maple_planks", "maple_log_awakened", "maple_log_trap"}) {
			expectTrue("no second strip " + name, CustomBlockRules.strippedModel(prefix + "wood/maple/" + name) == null);
		}
		expectTrue("unknown pack has no matching stripped model", !CustomBlockRules.canStrip(otherNote));
		checkSupport();
		checkHands();
		checkMiningMaterials();
		var cracks = new MiningFeedback.Cracks();
		cracks.tick(5, true);
		expectTrue("initial estimate starts at stage zero", cracks.shown() == 0);
		cracks.tick(7, true);
		int heldStage = cracks.shown();
		expectTrue("late packet cannot erase current cracks", cracks.packet(0) == heldStage
			&& cracks.packet(-1) == heldStage && cracks.packet(255) == heldStage);
		cracks.packet(9);
		cracks.tick(0, true);
		expectTrue("catch up one stage per tick", cracks.shown() == heldStage + 1);
		cracks.tick(9, false);
		expectTrue("late positive acknowledgement stays continuous", cracks.shown() == heldStage + 2);
		var ordinary = new MiningFeedback.Cracks();
		ordinary.tick(5, false);
		expectTrue("known vanilla stage retained", ordinary.shown() == 5);
		expectTrue("fresh target has no residual crack", new MiningFeedback.Cracks().shown() == -1);
		float feedback = 0;
		boolean monotone = true;
		for (int i = 0; i < 80; i++) {
			float next = MiningFeedback.nextEstimate(feedback, 0.56666666F, 5);
			monotone &= next >= feedback && next < 0.9F;
			feedback = next;
		}
		expectTrue("visual estimate never completes", monotone && feedback > 0.8F);
		expectTrue("latency spreads out cracks", MiningFeedback.nextEstimate(0, 0.5F, 6)
			< MiningFeedback.nextEstimate(0, 0.5F, 1));
		expectTrue("invalid estimates ignored", MiningFeedback.nextEstimate(0.2F, Float.NaN, 0) == 0.2F
			&& MiningFeedback.nextEstimate(0.2F, 0, 0) == 0.2F);
		expectTrue("no preview on rejection", !CustomBlockRules.resultAllowsPlacement(net.minecraft.world.InteractionResult.FAIL));

		// The client's own answer decides too: SUCCESS means a menu or a note block took the click.
		expectTrue("placement allowed after PASS",
			CustomBlockRules.resultAllowsPlacement(net.minecraft.world.InteractionResult.PASS));
		expectTrue("no placement after SUCCESS",
			!CustomBlockRules.resultAllowsPlacement(net.minecraft.world.InteractionResult.SUCCESS));
		expectTrue("no placement after SUCCESS_SERVER",
			!CustomBlockRules.resultAllowsPlacement(net.minecraft.world.InteractionResult.SUCCESS_SERVER));

		expectEmpty("non note block is not a custom block",
			OrqolBlockRegistry.find(Blocks.TRIPWIRE.defaultBlockState()));

		// The bundled state table has to carry the values the server really uses: the client shows the
		// block immediately from this entry before the server's update arrives, so a wrong note value
		// makes placing that block look different from every other furniture block. The maple log was
		// listed as note 0 while the game learns note 1, which is exactly how that shows up as
		// "the block interaction feels different".
		checkBundledBlockStates();

		System.out.println("note blocks registered: " + BuiltInRegistries.BLOCK.size());
		if (failures > 0) {
			System.out.println("FAILED: " + failures + " check(s)");
			System.exit(1);
		}
		System.out.println("all block matching checks passed");
	}

	private static void checkMiningMaterials() {
		var models = MiningMaterials.readCatalog();
		String prefix = "originrealms:block/misc_blocks/";
		expectTrue("mining catalog present", models.size() >= 550);
		for (var entry : java.util.Map.ofEntries(
				java.util.Map.entry("wood/maple/stripped_maple_log_1", Blocks.OAK_LOG),
				java.util.Map.entry("mushroom/vertical_fungal_planks", Blocks.OAK_PLANKS),
				java.util.Map.entry("earth/slate", Blocks.STONE),
				java.util.Map.entry("earth/ashen/ashen_sand", Blocks.SAND),
				java.util.Map.entry("earth/ashen/ashen_sandstone", Blocks.SANDSTONE),
				java.util.Map.entry("earth/loam/loam", Blocks.DIRT),
				java.util.Map.entry("earth/loam/loam_gold_ore", Blocks.GOLD_ORE),
				java.util.Map.entry("earth/chiseled_mud_bricks", Blocks.MUD_BRICKS),
				java.util.Map.entry("indev/indev_gravel", Blocks.GRAVEL),
				java.util.Map.entry("earth/packed_dirt", Blocks.DIRT),
				java.util.Map.entry("moss/grass_not_registered", Blocks.AIR),
				java.util.Map.entry("moss/moss_block", Blocks.MOSS_BLOCK),
				java.util.Map.entry("quilted_wool/quilted_wool_blue", BuiltInRegistries.BLOCK.getValue(
					net.minecraft.resources.Identifier.withDefaultNamespace("white_wool")))).entrySet()) {
			expectTrue("material " + entry.getKey(), models.getOrDefault(prefix + entry.getKey(),
				Blocks.AIR.defaultBlockState()).is(entry.getValue()));
		}
		for (String model : new String[]{"fishing_barrel/fishing_barrel", "farming/plant_box", "forge/forge_open",
				"earth/echo_block/echo_block", "earth/unlisted_stone"}) {
			expectTrue("do not guess " + model, !models.containsKey(prefix + model));
		}
		var variants = new com.google.gson.JsonObject();
		var oreVariants = com.google.gson.JsonParser.parseString("""
			{
			  "instrument=guitar,note=15,powered=false":{"model":"block/lapis_ore"},
			  "powered=false,note=4,instrument=xylophone":[{"model":"minecraft:block/deepslate_lapis_ore"},{"model":"block/deepslate_lapis_ore","y":90}],
			  "instrument=guitar,note=15,powered=true":{"model":"originrealms:block/misc_blocks/earth/loam/loam_gold_ore"},
			  "instrument=banjo,note=10,powered=false":{"model":"originrealms:block/minerals/ruby/ruby_ore"},
			  "instrument=harp,note=0,powered=false":{"model":"minecraft:block/note_block"},
			  "instrument=harp,note=1,powered=false":[{"model":"block/lapis_ore"},{"model":"block/diamond_ore"}],
			  "instrument=harp,note=2,powered=false":[{"model":"block/gold_ore"},{}],
			  "instrument=harp,note=3,powered=false":{"model":"other:block/coal_ore"},
			  "instrument=harp,note=4,powered=false":{"model":"minecraft:block/unknown_ore"},
			  "note=15":{"model":"block/lapis_ore"}
			}""").getAsJsonObject();
		var ores = MiningMaterials.oreVariants(oreVariants, models);
		expectTrue("only exact vanilla ore models", ores.size() == 2);
		var lapis = Blocks.NOTE_BLOCK.defaultBlockState()
			.setValue(net.minecraft.world.level.block.NoteBlock.INSTRUMENT, NoteBlockInstrument.GUITAR)
			.setValue(net.minecraft.world.level.block.NoteBlock.NOTE, 15);
		expectTrue("guitar A lapis", ores.get(lapis) == Blocks.LAPIS_ORE.defaultBlockState());
		expectTrue("rotated deep lapis", ores.containsValue(Blocks.DEEPSLATE_LAPIS_ORE.defaultBlockState()));
		expectTrue("no ore mapping without the pack", MiningMaterials.noteOre(lapis) == null);
		String key = "instrument=banjo,note=3,powered=false";
		var log = new com.google.gson.JsonObject();
		log.addProperty("model", prefix + "wood/maple/maple_log");
		var arr = new com.google.gson.JsonArray();
		arr.add(log);
		variants.add(key, arr);
		expectTrue("one exact variant", com.orqol.compat.jade.JadeBlockNames.miningVariants(
			Blocks.NOTE_BLOCK, variants, models).size() == 1);
		var stone = new com.google.gson.JsonObject();
		stone.addProperty("model", prefix + "earth/slate");
		arr.add(stone);
		expectTrue("mixed materials must abstain", com.orqol.compat.jade.JadeBlockNames.miningVariants(
			Blocks.NOTE_BLOCK, variants, models).isEmpty());
		variants.remove(key);
		variants.add("note=3", log);
		expectTrue("partial notes must abstain", com.orqol.compat.jade.JadeBlockNames.miningVariants(
			Blocks.NOTE_BLOCK, variants, models).isEmpty());
	}

	private static void checkSupport() {
		BlockPos base = new BlockPos(-3, 70, 4);
		Vec3 center = Vec3.atCenterOf(base);
		var top = new BlockHitResult(center, Direction.UP, base, false);
		var box = new AABB(-2.8, 72, 4.2, -2.2, 73.8, 4.8);
		expectTrue("support at feet", BlockPlacePredictor.underfoot(box, top, false));
		expectTrue("jump near peak", BlockPlacePredictor.underfoot(box.move(0, 0.25, 0), top, false));
		expectTrue("no support through body", !BlockPlacePredictor.underfoot(box.move(0, -0.01, 0), top, false));
		expectTrue("next floor excluded", !BlockPlacePredictor.underfoot(box.move(0, 1, 0), top, false));
		expectTrue("alongside excluded", !BlockPlacePredictor.underfoot(box.move(1, 0, 0), top, false));
		expectTrue("side face excluded", !BlockPlacePredictor.underfoot(box, new BlockHitResult(center, Direction.WEST, base, false), false));
		expectTrue("miss excluded", !BlockPlacePredictor.underfoot(box, BlockHitResult.miss(center, Direction.UP, base), false));
		expectTrue("crouch jump at peak", BlockPlacePredictor.underfoot(box.move(0, 0.24, 0), top, true));
		expectTrue("crouch below ceiling", !BlockPlacePredictor.underfoot(box.move(0, -0.02, 0), top, true));
		expectTrue("crouch misses", !BlockPlacePredictor.underfoot(box, BlockHitResult.miss(center, Direction.UP, base), true));
		for (Direction face : Direction.Plane.HORIZONTAL) {
			var side = new BlockHitResult(center, face, base, false);
			var edge = box.move(face.getStepX() * 0.28, -1, face.getStepZ() * 0.28);
			expectTrue("crouch bridge " + face, BlockPlacePredictor.underfoot(edge, side, true));
			expectTrue("ordinary bridge unchanged " + face, !BlockPlacePredictor.underfoot(edge, side, false));
			expectTrue("crouch beside feet " + face, !BlockPlacePredictor.underfoot(box.move(0, -1, 0), side, true));
		}
		expectTrue("no bottom placement", !BlockPlacePredictor.underfoot(box.move(0, -2, 0),
			new BlockHitResult(center, Direction.DOWN, base, false), true));
	}

	private static void checkHands() {
		Items.PAPER.builtInRegistryHolder().bindComponents(DataComponentMap.EMPTY);
		ItemStack paper = new ItemStack(Items.PAPER);
		paper.set(DataComponents.MAX_STACK_SIZE, 64);
		expectTrue("paper building carrier", CustomBlockItemPredictor.isPlaceableProxy(paper));
		ItemStack food = paper.copy();
		food.set(DataComponents.FOOD, new net.minecraft.world.food.FoodProperties.Builder().nutrition(2).build());
		expectTrue("food cannot learn", !CustomBlockItemPredictor.isPlaceableProxy(food));
		ItemStack drink = paper.copy();
		drink.set(DataComponents.CONSUMABLE, net.minecraft.world.item.component.Consumable.builder().build());
		expectTrue("consumable cannot learn", !CustomBlockItemPredictor.isPlaceableProxy(drink));
		CompoundTag pieData = new CompoundTag(), pie = new CompoundTag();
		pie.putString("id", "originrealms:blueberry_pie");
		pieData.put("$polymer:stack", pie);
		paper.set(DataComponents.CUSTOM_DATA, CustomData.of(pieData));
		expectTrue("server-only pie cannot learn", !CustomBlockItemPredictor.isPlaceableProxy(paper));
		expectTrue("pie cannot simulate building", !BlockPlacePredictor.isBlock(paper));
		for (Item item : new Item[]{Items.BUCKET, Items.WATER_BUCKET, Items.COD_BUCKET, Items.SALMON_BUCKET,
				Items.PUFFERFISH_BUCKET, Items.TROPICAL_FISH_BUCKET, Items.LAVA_BUCKET, Items.MILK_BUCKET,
				Items.POWDER_SNOW_BUCKET, Items.AXOLOTL_BUCKET, Items.TADPOLE_BUCKET, Items.SULFUR_CUBE_BUCKET,
				Items.DIAMOND_AXE, Items.DIAMOND_SHOVEL, Items.BRUSH, Items.FISHING_ROD, Items.STICK, Items.STONE}) {
			item.builtInRegistryHolder().bindComponents(DataComponentMap.EMPTY);
			ItemStack stack = new ItemStack(item);
			expectTrue("normal hand classification " + item, BlockPlacePredictor.isBlock(stack) == (item == Items.STONE));
			boolean bucket = item == Items.BUCKET || item == Items.WATER_BUCKET || item == Items.COD_BUCKET
				|| item == Items.SALMON_BUCKET || item == Items.PUFFERFISH_BUCKET || item == Items.TROPICAL_FISH_BUCKET;
			expectTrue("barrel item " + item, com.orqol.client.SmartBlockHands.barrelItem(stack)
				== bucket);
			if (item == Items.FISHING_ROD) {
				ItemStack caught = stack.copy();
				caught.set(DataComponents.ITEM_MODEL, net.minecraft.resources.Identifier.withDefaultNamespace(
					"custom/misc_items/fishing_rods/generated/bass"));
				expectTrue("ignore rod model", !com.orqol.client.SmartBlockHands.barrelItem(caught));
			}
			CompoundTag data = new CompoundTag(), polymer = new CompoundTag();
			String id = item == Items.COD_BUCKET ? "originrealms:bass_bucket"
				: item == Items.DIAMOND_AXE ? "originrealms:legendary_axe" : "originrealms:unclassified";
			polymer.putString("id", id);
			data.put("$polymer:stack", polymer);
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
			if (item == Items.DIAMOND_AXE) {
				stack.set(DataComponents.MAX_DAMAGE, 100);
				stack.set(DataComponents.DAMAGE, 1);
				ItemStack refreshed = stack.copy();
				refreshed.setDamageValue(2);
				expectTrue("same tool on damage refresh", MiningFeedback.cosmeticRefresh(stack, refreshed));
				ItemStack componentUpdate = stack.copy();
				componentUpdate.set(DataComponents.REPAIR_COST, 1);
				expectTrue("same Polymer axe with changed components restarts",
					!MiningFeedback.cosmeticRefresh(stack, componentUpdate));
				componentUpdate.setDamageValue(2);
				expectTrue("damage cannot hide a simultaneous tool change",
					!MiningFeedback.cosmeticRefresh(stack, componentUpdate));
				refreshed.remove(DataComponents.CUSTOM_DATA);
				expectTrue("changed tool identity", !MiningFeedback.cosmeticRefresh(stack, refreshed));
			}
			if (item == Items.BUCKET) expectTrue("unrelated wrapped bucket", !com.orqol.client.SmartBlockHands.barrelItem(stack));
			if (item == Items.COD_BUCKET) expectTrue("bass bucket", com.orqol.client.SmartBlockHands.barrelItem(stack));
			expectTrue("no simulated sneak for " + item + " carrying " + id, !BlockPlacePredictor.isBlock(stack));
		}
		expectTrue("chisel is not a block", com.orqol.client.CustomBlockItemPredictor.looksLikeTool("originrealms:chisel"));
		expectTrue("empty hand", !BlockPlacePredictor.isBlock(ItemStack.EMPTY));
	}

	/**
	 * The built-in note states decide what the client draws the instant a piece of furniture is
	 * placed, before the server's block update arrives. A stale value is exactly what makes one block
	 * "behave differently from the others", and that is how the maple log shipped as note 0 while the
	 * game learns note 1.
	 */
	private static void checkBundledBlockStates() {
		String text;
		try (java.io.InputStream in = BlocksSelfTest.class
				.getResourceAsStream("/assets/orqol/blockstates.json")) {
			expectTrue("bundled note states present", in != null);
			if (in == null) {
				return;
			}
			text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		} catch (java.io.IOException e) {
			expectTrue("bundled note states readable", false);
			return;
		}

		com.google.gson.JsonObject object = com.google.gson.JsonParser.parseString(text).getAsJsonObject();
		expectTrue("bundled note states not empty", object.size() >= 4);
		for (String id : object.keySet()) {
			com.google.gson.JsonObject state = object.getAsJsonObject(id);
			boolean valid = state.has("instrument") && state.has("note") && state.has("powered")
				&& state.get("note").getAsInt() >= 0 && state.get("note").getAsInt() <= 24;
			expectTrue("bundled note state is well formed: " + id, valid);
		}

		// The value the game learns for a maple log; the table used to say 0.
		expectTrue("maple log carries the learned note",
			object.has("originrealms:maple_log")
				&& object.getAsJsonObject("originrealms:maple_log").get("note").getAsInt() == 1);
	}

	private static void expectPresent(String name, java.util.Optional<?> value) {
		expectTrue(name, value.isPresent());
	}

	private static void expectEmpty(String name, java.util.Optional<?> value) {
		expectTrue(name, value.isEmpty());
	}

	private static void expectTrue(String name, boolean condition) {
		if (condition) {
			System.out.println("ok   " + name);
		} else {
			failures++;
			System.out.println("FAIL " + name);
		}
	}
}
