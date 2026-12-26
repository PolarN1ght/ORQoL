package com.orqol.hud;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import com.orqol.hud.RocketHudLayout.GravityRow;
import com.orqol.mixin.HudActionBarAccessor;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Optional;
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
	private static final Identifier HUD_FONT = Identifier.withDefaultNamespace("hud");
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

		Minecraft minecraft = Minecraft.getInstance();
		LocalPlayer player = minecraft.player;
		if (player == null) {
			return;
		}

		ItemStack boots = player.getItemBySlot(EquipmentSlot.FEET);
		RocketBootsData.Data data = RocketBootsData.read(boots);
		if (!data.isRocket()) {
			if (!config.rocketHudPreview) {
				diagnose(boots);
				return;
			}
			// Preview mode: pretend the player wears a partially drained 60 charge item.
			data = new RocketBootsData.Data(60, 45.0);
			if (!previewLogged) {
				previewLogged = true;
				OrQol.LOGGER.info("[ORQoL] drawing a preview rocket row (no rocket boots detected)");
			}
		} else if (!fuelLogged) {
			fuelLogged = true;
			OrQol.LOGGER.info("[ORQoL] rocket fuel read as {} of {} charges, item {}", data.fuelRemaining(),
				data.fuelTotal(), RocketBootsData.describe(boots));
		}
		// Same row maths as vanilla Hud.extractPlayerHealth in 26.3.
		double maxHealth = player.getAttributeValue(Attributes.MAX_HEALTH);
		int absorption = (int) Math.ceil(player.getAbsorptionAmount());
		int healthRows = (int) Math.ceil((maxHealth + absorption) / 2.0F / 10.0F);
		int healthRowHeight = Math.max(10 - (healthRows - 2), 3);
		boolean armour = player.getArmorValue() > 0;

		List<RocketHudLayout.Slot> slots = RocketHudLayout.compute(data.fuelTotal(), data.fuelRemaining(),
			graphics.guiWidth(), graphics.guiHeight(), healthRows, healthRowHeight, armour,
			config.rocketHudRowOffset, config.rocketHudXOffset, gravityRow(minecraft));

		for (RocketHudLayout.Slot slot : slots) {
			drawIcon(graphics, RocketIcon.template(slot.state()), slot.x(), slot.y());
		}
	}

	private static GravityRow gravityRow(Minecraft minecraft) {
		if (minecraft.gui == null || !(minecraft.gui.hud instanceof HudActionBarAccessor hud)
				|| hud.orqol$actionBarTicks() <= 0) {
			return GravityRow.NONE;
		}
		var message = hud.orqol$actionBar();
		if (message == null) {
			return GravityRow.NONE;
		}
		// The same private-use characters also occur in unrelated fonts. Visit with inherited styles.
		return message.<GravityRow>visit((style, text) -> {
			if (style.getFont() instanceof FontDescription.Resource font && HUD_FONT.equals(font.id())) {
				for (int i = 0; i < text.length(); i++) {
					switch (text.charAt(i)) {
						case '\uE010', '\uE012', '\uE014' -> { return Optional.of(GravityRow.UPPER); }
						case '\uE018', '\uE020', '\uE022' -> { return Optional.of(GravityRow.LOWER); }
					}
				}
			}
			return Optional.empty();
		}, Style.EMPTY).orElse(GravityRow.NONE);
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

