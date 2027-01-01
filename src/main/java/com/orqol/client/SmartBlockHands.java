package com.orqol.client;

import com.orqol.blocks.CustomBlockRules;
import com.orqol.compat.jade.JadeBlockNames;
import com.orqol.compat.jade.JadeFurnitureNames;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.slf4j.LoggerFactory;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/** One press owns a tool action or a building run. Vanilla handles all other clicks. */
public final class SmartBlockHands {
	private enum Action { STRIP, BRUSH, BARREL, CHISEL }
	private static final InteractionHand[] NONE = {};
	private Action locked;
	private InteractionHand toolHand;
	private BlockPos lastTarget;
	private InteractionHand building;
	private BlockPos pendingLog;
	private InteractionHand pendingHand;
	private boolean selectedTool;
	private boolean active;
	private int slot;

	public void reset() {
		locked = null;
		toolHand = null;
		lastTarget = null;
		building = pendingHand = null;
		pendingLog = null;
		selectedTool = active = false;
	}

	public boolean selectedTool() { return selectedTool; }
	public boolean active() { return active; }

	public boolean trackBuilding(LocalPlayer player, InteractionHand hand) {
		if (!active || locked != null || building != null) return false;
		InteractionHand other = hand == MAIN_HAND ? OFF_HAND : MAIN_HAND;
		return player.getItemInHand(other).is(ItemTags.AXES) && builder(player.getItemInHand(hand));
	}

	public void placed(InteractionHand hand) {
		building = hand;
	}

	// With instant previews off, wait until the previously empty cell actually becomes a log.
	public void pendingLog(InteractionHand hand, BlockPos pos) {
		pendingLog = pos.immutable();
		pendingHand = hand;
	}

	public InteractionHand[] select(Minecraft client, InteractionHand[] vanilla) {
		selectedTool = false;
		LocalPlayer player = client.player;
		if (player == null || client.level == null || player.isSpectator() || player.isSecondaryUseActive()
				|| player.input != null && player.input.keyPresses != null && player.input.keyPresses.shift()
				|| !OrqolConfig.get().smartBlockHands || OrqolConfig.get().safeMode || !CustomBlockRules.enabled()) {
			reset();
			return vanilla;
		}
		int current = player.getInventory().getSelectedSlot();
		if (client.options == null || !client.options.keyUse.isDown() || current != slot) reset();
		slot = current;
		active = true;
		if (!(client.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
			return vanilla;
		}
		BlockPos pos = hit.getBlockPos();
		BlockState state = client.level.getBlockState(pos);
		Action action = action(client, pos, state);
		if (locked != null) {
			// An acknowledgement may change the block, the stack or both. Never turn the
			// remainder of a tool press into a placement, even after a rejected action.
			if (locked != Action.STRIP || action != locked || pos.equals(lastTarget)
					|| !matches(player, toolHand, action)) return NONE;
			return tool(toolHand, action, pos);
		}
		if (action == null) return vanilla;
		ItemStack main = player.getMainHandItem(), off = player.getOffhandItem();
		boolean mainTool = matches(player, MAIN_HAND, action);
		boolean offTool = matches(player, OFF_HAND, action);
		if (!mainTool && !offTool) return vanilla;
		// A freshly placed log under the crosshair must not flip continuous building to stripping.
		if (action == Action.STRIP) {
			if (building == null && pos.equals(pendingLog)) building = pendingHand;
			if (building != null && builder(player.getItemInHand(building))) return new InteractionHand[]{building};
		}
		if (mainTool && (offTool || builder(off))) return tool(MAIN_HAND, action, pos);
		if (offTool && (builder(main) || main.isEmpty()
				|| action == Action.BRUSH && main.is(ItemTags.SHOVELS))) return tool(OFF_HAND, action, pos);
		return vanilla;
	}

	private InteractionHand[] tool(InteractionHand hand, Action action, BlockPos pos) {
		locked = action;
		toolHand = hand;
		lastTarget = pos.immutable();
		selectedTool = true;
		if (BreakFlickerFilter.isWatching()) {
			LoggerFactory.getLogger("orqol").info("[ORQoL] smart hands {} {} at {}", action, hand, pos);
		}
		return new InteractionHand[]{hand};
	}

	private static Action action(Minecraft client, BlockPos pos, BlockState state) {
		if (SuspiciousBlockGuard.isSuspicious(state)) return Action.BRUSH;
		if (state.is(Blocks.BARRIER)) {
			if (!chisel(client.player.getMainHandItem()) && !chisel(client.player.getOffhandItem())) return null;
			return JadeFurnitureNames.barrierAnchor(client.level, pos) != null ? Action.CHISEL : null;
		}
		if (!state.is(Blocks.NOTE_BLOCK)) return null;
		String model = JadeBlockNames.noteModel(state);
		if (model == null) return null;
		if (model.equals("originrealms:block/misc_blocks/fishing_barrel/fishing_barrel")) return Action.BARREL;
		if (model.startsWith("originrealms:block/furniture/")) return Action.CHISEL;
		return CustomBlockRules.canStrip(state) ? Action.STRIP : null;
	}

	private static boolean builder(ItemStack item) {
		if (item.isEmpty() || item.has(DataComponents.CONSUMABLE)) return false;
		if (BlockPlacePredictor.isBlock(item)) return true;
		String id = CustomBlockItemPredictor.polymerId(item);
		return id != null && CustomBlockItemPredictor.isPlaceableProxy(item) && JadeBlockNames.canLearnPlacement(item, id);
	}

	private static boolean chisel(ItemStack item) {
		return "originrealms:chisel".equals(CustomBlockItemPredictor.polymerId(item));
	}

	private static boolean matches(LocalPlayer player, InteractionHand hand, Action action) {
		ItemStack item = player.getItemInHand(hand);
		if (item.isEmpty() || item.isBroken() || player.getCooldowns().isOnCooldown(item)
				|| !item.isItemEnabled(player.level().enabledFeatures())) return false;
		return switch (action) {
			case STRIP -> item.is(ItemTags.AXES);
			case BRUSH -> item.is(Items.BRUSH);
			case BARREL -> barrelItem(item);
			case CHISEL -> chisel(item);
		};
	}

	public static boolean barrelItem(ItemStack item) {
		if (item.is(Items.COD_BUCKET) || item.is(Items.SALMON_BUCKET) || item.is(Items.PUFFERFISH_BUCKET)
				|| item.is(Items.TROPICAL_FISH_BUCKET) || item.is(Items.WATER_BUCKET)) return true;
		String id = CustomBlockItemPredictor.polymerId(item);
		if (item.is(Items.BUCKET)) return id == null || id.equals("minecraft:bucket") || id.equals("originrealms:bucket");
		return false;
	}
}
