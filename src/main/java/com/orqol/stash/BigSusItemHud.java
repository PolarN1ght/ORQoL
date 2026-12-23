package com.orqol.stash;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;

/**
 * "Big Sus Item": after brushing a suspicious block past stage 1, show the item inside it large on
 * screen. Purely client-side; uses the same DUSTED property and block entity as OR Stash.
 */
public final class BigSusItemHud implements HudElement {
	private static boolean failed;

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		if (failed) {
			return;
		}
		try {
			render(graphics);
		} catch (Throwable t) {
			failed = true;
			OrQol.LOGGER.warn("[ORQoL] brush preview disabled after an error", t);
		}
	}

	private static void render(GuiGraphicsExtractor graphics) {
		OrqolConfig config = OrqolConfig.get();
		if (!StashGate.active(config.bigSusItem)) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null) {
			return;
		}
		if (!(player.pick(player.blockInteractionRange(), 0.0F, false) instanceof BlockHitResult hit)) {
			return;
		}
		BlockState state = minecraft.level.getBlockState(hit.getBlockPos());
		if (!state.hasProperty(BlockStateProperties.DUSTED)) {
			return;
		}
		Integer dusted = state.getValue(BlockStateProperties.DUSTED);
		if (dusted == null || dusted <= 1) {
			return;
		}
		BlockEntity entity = minecraft.level.getBlockEntity(hit.getBlockPos());
		if (!(entity instanceof BrushableBlockEntity brushable)) {
			return;
		}
		ItemStack item = brushable.getItem();
		if (item == null || item.isEmpty()) {
			return;
		}
		float scale = (float) Math.max(0.0, Math.min(10.0, config.bigSusItemScale));
		if (scale <= 0.0F) {
			return;
		}
		int size = Math.round(16.0F * scale);
		int xCenter = (graphics.guiWidth() - size) / 2;
		int y = (graphics.guiHeight() - size) / 2;
		String position = config.bigSusItemPosition == null ? "left" : config.bigSusItemPosition;
		int x = switch (position) {
			case "right" -> xCenter + graphics.guiWidth() / 4;
			case "crosshair" -> xCenter;
			default -> xCenter - graphics.guiWidth() / 4;
		};
		var pose = graphics.pose();
		pose.pushMatrix();
		try {
			pose.translate(x, y);
			pose.scale(scale, scale);
			graphics.item(item, 0, 0);
		} finally {
			pose.popMatrix();
		}
	}
}
