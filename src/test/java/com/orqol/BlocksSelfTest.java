package com.orqol;

import com.orqol.blocks.CustomBlockRules;
import com.orqol.blocks.OrqolBlockRegistry;
import net.minecraft.SharedConstants;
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

		// interaction rules: known non-interactable and unknown custom states are swallowed,
		// known intractable and pristine vanilla note blocks are not
		expectTrue("vanilla note block stays playable", !CustomBlockRules.shouldSwallowInteraction(false, false,
			CustomBlockRules.isVanillaDefaultState(Blocks.NOTE_BLOCK.defaultBlockState())));
		expectTrue("custom decorated state is swallowed", CustomBlockRules.shouldSwallowInteraction(false, false,
			CustomBlockRules.isVanillaDefaultState(otherNote)));
		expectTrue("plant box stays clickable", !CustomBlockRules.shouldSwallowInteraction(true, true,
			CustomBlockRules.isVanillaDefaultState(plantBox)));
		expectTrue("known decorative block swallowed", CustomBlockRules.shouldSwallowInteraction(true, false,
			CustomBlockRules.isVanillaDefaultState(plantBox)));

		checkFishingBarrelBuckets();

		// A click that opens a menu must not predict a placement: that ghost block next to a chest or
		// a workstation was the visible symptom of predicting there.
		expectTrue("no preview on a block with a menu",
			!CustomBlockRules.canPredictPlacement(true, false, false, false, false));
		expectTrue("preview against plain terrain",
			CustomBlockRules.canPredictPlacement(false, false, false, false, false));
		expectTrue("preview against decorative furniture",
			CustomBlockRules.canPredictPlacement(false, true, true, false, false));
		expectTrue("no preview on a clickable workstation",
			!CustomBlockRules.canPredictPlacement(false, true, true, true, false));
		expectTrue("no preview on a vanilla note block",
			!CustomBlockRules.canPredictPlacement(false, true, false, false, true));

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

		// held-item passthrough: only when the click would be swallowed, something is held and
		// the setting is on; real sneaking keeps vanilla behaviour and is handled before this
		expectTrue("swallowed + holding item + enabled passes through",
			CustomBlockRules.shouldPassToHeldItem(true, true, true));
		expectTrue("empty hand still swallowed", !CustomBlockRules.shouldPassToHeldItem(true, false, true));
		expectTrue("disabled setting still swallowed", !CustomBlockRules.shouldPassToHeldItem(true, true, false));
		expectTrue("clickable custom block never passed through",
			!CustomBlockRules.shouldPassToHeldItem(false, true, true));

		System.out.println("note blocks registered: " + BuiltInRegistries.BLOCK.size());
		if (failures > 0) {
			System.out.println("FAILED: " + failures + " check(s)");
			System.exit(1);
		}
		System.out.println("all block matching checks passed");
	}

	private static void checkFishingBarrelBuckets() {
		// No client data packs in this test JVM. Bind only the items we use.
		for (Item bucket : new Item[]{Items.BUCKET, Items.WATER_BUCKET, Items.COD_BUCKET, Items.SALMON_BUCKET,
				Items.PUFFERFISH_BUCKET, Items.TROPICAL_FISH_BUCKET}) {
			bucket.builtInRegistryHolder().bindComponents(DataComponentMap.EMPTY);
			expectTrue("barrel accepts " + bucket, CustomBlockRules.isFishingBarrelBucket(new ItemStack(bucket), null));
		}
		for (Item other : new Item[]{Items.LAVA_BUCKET, Items.MILK_BUCKET,
				Items.POWDER_SNOW_BUCKET, Items.AXOLOTL_BUCKET, Items.TADPOLE_BUCKET, Items.SULFUR_CUBE_BUCKET}) {
			other.builtInRegistryHolder().bindComponents(DataComponentMap.EMPTY);
			expectTrue("no barrel bypass for " + other, !CustomBlockRules.isFishingBarrelBucket(new ItemStack(other), null));
		}
		ItemStack empty = new ItemStack(Items.BUCKET);
		expectTrue("wrapped empty bucket", CustomBlockRules.isFishingBarrelBucket(empty, "minecraft:bucket"));
		expectTrue("custom bucket stays protected", !CustomBlockRules.isFishingBarrelBucket(empty, "originrealms:paint_bucket"));
		ItemStack bass = new ItemStack(Items.COD_BUCKET);
		CompoundTag data = new CompoundTag(), polymer = new CompoundTag();
		polymer.putString("id", "originrealms:bass_bucket");
		data.put("$polymer:stack", polymer);
		bass.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
		expectTrue("OR bass uses the cod bucket carrier", CustomBlockRules.isFishingBarrelBucket(bass,
			com.orqol.client.CustomBlockItemPredictor.polymerId(bass)));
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
