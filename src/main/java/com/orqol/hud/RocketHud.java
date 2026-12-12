package com.orqol.hud;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Draws the remaining "rocket" charges of Origin Realms Rocket Boots above the vanilla status bars.
 *
 * <p>See {@link RocketBootsData} for how the charge data is read from the item. Icons are drawn as
 * pixel art with {@link GuiGraphicsExtractor#fill}, so no texture assets are needed; the art itself
 * lives in {@link RocketIcon}.
 */
public class RocketHud implements HudElement {
	private static final Set<String> LOGGED_BOOT_SIGNATURES = ConcurrentHashMap.newKeySet();

	private static boolean previewLogged;
	private static boolean fuelLogged;
	private static boolean disabledByError;

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		if (disabledByError) {
			return;
		}
		try {
			extract(graphics);
		} catch (Throwable t) {
			// Never let a cosmetic HUD take the game down; disable ourselves and keep the trace.
			disabledByError = true;
			OrQol.LOGGER.error("[ORQoL] rocket HUD disabled after an error", t);
		}
	}

	private void extract(GuiGraphicsExtractor graphics) {
		OrqolConfig config = OrqolConfig.get();
		if (!config.rocketHudEnabled) {
			return;
		}

		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) {
			return;
		}

		ItemStack boots = player.getItemBySlot(EquipmentSlot.FEET);
		RocketBootsData.Data data = RocketBootsData.read(boots);
		if (!data.isRocket()) {			if (!config.rocketHudPreview) {
				diagnose(boots);
				return;
			}
			// Preview mode: pretend the player wears a partially drained 60 charge item.
			data = new RocketBootsData.Data(60, 45.0);
			if (!previewLogged) {
				previewLogged = true;
				OrQol.LOGGER.info("[ORQoL] drawing a preview rocket row (no rocket boots detected)");
			}
		}

		// Same row maths as vanilla Hud.extractPlayerHealth in 26.3.
		if (!fuelLogged) {
			fuelLogged = true;
			OrQol.LOGGER.info("[ORQoL] rocket fuel read as {} of {} charges, item {}", data.fuelRemaining(),
				data.fuelTotal(), RocketBootsData.describe(boots));
		}
		double maxHealth = player.getAttributeValue(Attributes.MAX_HEALTH);
		int absorption = (int) Math.ceil(player.getAbsorptionAmount());
		int healthRows = (int) Math.ceil((maxHealth + absorption) / 2.0F / 10.0F);
		int healthRowHeight = Math.max(10 - (healthRows - 2), 3);
		boolean armour = player.getArmorValue() > 0;

		List<RocketHudLayout.Slot> slots = RocketHudLayout.compute(data.fuelTotal(), data.fuelRemaining(),
			graphics.guiWidth(), graphics.guiHeight(), healthRows, healthRowHeight, armour,
			config.rocketHudRowOffset, config.rocketHudXOffset);

		for (RocketHudLayout.Slot slot : slots) {
			drawIcon(graphics, RocketIcon.template(slot.state()), slot.x(), slot.y());
		}
	}

	/**
	 * Logs once per distinct item shape why the boots were not recognised, so a server-side data
	 * change can be diagnosed from a player's log without guesswork.
	 */
	private static void diagnose(ItemStack boots) {
		if (boots.isEmpty()) {
			return;
		}
		// Cheap signature first, so the NBT walk only happens once per distinct item shape.
		String signature = boots.getItem() + "|" + RocketBootsData.customModelData(boots);
		if (LOGGED_BOOT_SIGNATURES.size() > 32 || !LOGGED_BOOT_SIGNATURES.add(signature)) {
			return;
		}
		OrQol.LOGGER.info("[ORQoL] rocket boots not detected: {}", RocketBootsData.describe(boots));
	}

	private static void drawIcon(GuiGraphicsExtractor graphics, String[] template, int x, int y) {
		for (int row = 0; row < template.length; row++) {
			String line = template[row];
			for (int col = 0; col < line.length(); col++) {
				int colour = RocketIcon.colourOf(line.charAt(col));
				if (colour != 0) {
					graphics.fill(x + col, y + row, x + col + 1, y + row + 1, colour);
				}
			}
		}
	}
}

