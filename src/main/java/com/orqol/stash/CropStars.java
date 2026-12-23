package com.orqol.stash;

import com.mojang.blaze3d.platform.NativeImage;
import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import java.io.InputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * Crop quality stars: draw the server's star shape in a quality colour on the crop's hotbar /
 * inventory slot. The bitmap is loaded from the OR resource pack at runtime (no copied art).
 */
public final class CropStars {
	private static final Identifier SOURCE =
		Identifier.withDefaultNamespace("textures/custom_ui/crop_star.png");
	private static final Identifier[] TEXTURES = {
		OrQol.id("stash/crop_star_one"),
		OrQol.id("stash/crop_star_two"),
		OrQol.id("stash/crop_star_three")
	};
	/** Quality tag characters in the item name: one, two, three stars. */
	private static final char[] QUALITY = {'\uA8B4', '\uA8B3', '\uA8B2'};
	private static final int[][] PALETTES = {
		{113, 127, 123, 147, 159, 156, 235, 250, 243},
		{174, 77, 25, 225, 126, 16, 255, 242, 143},
		{26, 170, 167, 74, 237, 217, 213, 255, 246}
	};

	private static boolean attempted;
	private static boolean loaded;
	private static int width = 8;
	private static int height = 8;
	private static boolean failed;

	private CropStars() {
	}

	public static void render(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y) {
		if (stack == null || stack.isEmpty() || failed) {
			return;
		}
		if (!StashGate.active(OrqolConfig.get().cropStars)) {
			return;
		}
		if (!stack.has(DataComponents.FOOD)) {
			return;
		}
		int quality = quality(stack);
		if (quality < 0) {
			return;
		}
		if (!ensureTextures(graphics)) {
			return;
		}
		Identifier texture = TEXTURES[quality];
		if (texture != null) {
			graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 0.0F, 0.0F,
				width, height, width, height);
		}
	}

	private static int quality(ItemStack stack) {
		String name = TooltipSupport.rawItemName(stack);
		if (name.isEmpty()) {
			return -1;
		}
		char tag = name.charAt(0);
		for (int i = 0; i < QUALITY.length; i++) {
			if (tag == QUALITY[i]) {
				return i;
			}
		}
		return -1;
	}

	private static boolean ensureTextures(GuiGraphicsExtractor graphics) {
		if (loaded) {
			return true;
		}
		if (attempted) {
			return false;
		}
		attempted = true;
		try {
			Minecraft minecraft = Minecraft.getInstance();
			var resource = minecraft.getResourceManager().getResource(SOURCE).orElse(null);
			if (resource == null) {
				failed = true;
				return false;
			}
			NativeImage source;
			try (InputStream in = resource.open()) {
				source = NativeImage.read(in);
			}
			width = source.getWidth();
			height = source.getHeight();
			for (int quality = 0; quality < 3; quality++) {
				NativeImage target = new NativeImage(width, height, true);
				for (int py = 0; py < height; py++) {
					for (int px = 0; px < width; px++) {
						int argb = source.getPixel(px, py);
						int alpha = (argb >>> 24) & 0xFF;
						if (alpha == 0) {
							target.setPixel(px, py, 0);
							continue;
						}
						int rgb = recolor((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, quality);
						target.setPixel(px, py, (alpha << 24) | rgb);
					}
				}
				Identifier textureId = TEXTURES[quality];
				DynamicTexture texture = new DynamicTexture(() -> textureId.toString(), target);
				minecraft.getTextureManager().register(textureId, texture);
			}
			source.close();
			loaded = true;
			return true;
		} catch (Throwable t) {
			failed = true;
			OrQol.LOGGER.warn("[ORQoL] crop star texture unavailable", t);
			return false;
		}
	}

	private static int recolor(int r, int g, int b, int quality) {
		// The OR star bitmap uses three colours; classify by brightness and map them onto the
		// same dark/mid/highlight ramp that OR Stash uses for its one/two/three-star icons.
		float luminance = (0.2126F * r + 0.7152F * g + 0.0722F * b) / 255.0F;
		int slot = luminance < 0.68F ? 0 : (luminance < 0.88F ? 3 : 6);
		int[] palette = PALETTES[quality];
		return (palette[slot] << 16) | (palette[slot + 1] << 8) | palette[slot + 2];
	}
}
