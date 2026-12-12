package com.orqol.font;

import com.mojang.blaze3d.font.GlyphBitmap;
import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.gui.font.GlyphRenderTypes;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;

/**
 * 大字形独立纹理（移植 lingua-franca 的 {@code LargeGlyphSupport}）。
 *
 * <p>原版 {@code FontTexture} 把字体图集硬编码成 256×256；位图字体里超过这条线的字形会被
 * 静默塞进「缺字方块」。2 倍分辨率的中文 UI 字体（512×512）正好撞在这个限制上，所以这里在
 * {@code GlyphStitcher#stitch} 阶段把这些字形改成「各自一张专用纹理」。
 *
 * <p>只处理边长 >256 且 ≤2048 的字形；任何异常都释放刚建好的纹理并返回 null，让原版逻辑继续走
 * （最多退化成缺字方块，不会崩）。
 *
 * <p>开关：{@code config.orqol.json} 的 {@code largeGlyphs}（默认开）。没有大字形时它一次也不触发。
 */
public final class LargeGlyphSupport {
	static final int VANILLA_FONT_TEXTURE_SIZE = 256;
	static final int MAX_LARGE_GLYPH_SIZE = 2048;
	/** 与原版 {@code FontTexture} 相同的 usage 掩码（COPY_DST | COPY_SRC | TEXTURE_BINDING）。 */
	private static final int TEXTURE_USAGE = 7;
	/** UV 内缩 0.01 像素，避免相邻采样溢出。 */
	private static final float UV_INSET = 0.01f;

	private LargeGlyphSupport() {
	}

	public static boolean needsLargeTexture(int width, int height) {
		return width > 0
			&& height > 0
			&& (width > VANILLA_FONT_TEXTURE_SIZE || height > VANILLA_FONT_TEXTURE_SIZE)
			&& width <= MAX_LARGE_GLYPH_SIZE
			&& height <= MAX_LARGE_GLYPH_SIZE;
	}

	/**
	 * 为一个大字形建专用纹理并返回可直接使用的 {@link BakedSheetGlyph}。
	 *
	 * @return null 表示「不是大字形」或「失败，请走原版」
	 */
	public static BakedSheetGlyph stitchLarge(TextureManager textureManager,
			Identifier texturePrefix, List<Identifier> trackedIds, GlyphInfo info, GlyphBitmap bitmap) {
		if (textureManager == null || texturePrefix == null || info == null || bitmap == null) {
			return null;
		}
		int width = bitmap.getPixelWidth();
		int height = bitmap.getPixelHeight();
		if (!needsLargeTexture(width, height)) {
			return null;
		}
		Identifier id = texturePrefix.withSuffix("_orqol_" + trackedIds.size());
		boolean colored = bitmap.isColored();
		GlyphRenderTypes renderTypes = colored
			? GlyphRenderTypes.createForColorTexture(id)
			: GlyphRenderTypes.createForGrayscaleTexture(id);
		LargeGlyphTexture texture = null;
		boolean registered = false;
		try {
			texture = new LargeGlyphTexture(id::toString, width, height, colored);
			bitmap.upload(0, 0, texture.getTexture());
			textureManager.register(id, texture);
			registered = true;
			trackedIds.add(id);

			float fw = width;
			float fh = height;
			float u0 = UV_INSET / fw;
			float u1 = (fw - UV_INSET) / fw;
			float v0 = UV_INSET / fh;
			float v1 = (fh - UV_INSET) / fh;
			return new BakedSheetGlyph(info, renderTypes, texture.getTextureView(), u0, u1, v0, v1,
				bitmap.getLeft(), bitmap.getRight(), bitmap.getTop(), bitmap.getBottom());
		} catch (Throwable t) {
			if (registered) {
				try {
					textureManager.release(id);
				} catch (Throwable ignored) {
				}
			} else if (texture != null) {
				try {
					texture.close();
				} catch (Throwable ignored) {
				}
			}
			return null;
		}
	}

	public static void releaseAll(TextureManager textureManager, List<Identifier> trackedIds) {
		if (trackedIds.isEmpty()) {
			return;
		}
		for (Identifier id : trackedIds) {
			try {
				if (textureManager != null && id != null) {
					textureManager.release(id);
				}
			} catch (Throwable ignored) {
			}
		}
		trackedIds.clear();
	}

	private static final class LargeGlyphTexture extends AbstractTexture {
		LargeGlyphTexture(Supplier<String> label, int width, int height, boolean colored) {
			GpuDevice device = RenderSystem.getDevice();
			this.texture = device.createTexture(label, TEXTURE_USAGE,
				colored ? GpuFormat.RGBA8_UNORM : GpuFormat.R8_UNORM, width, height, 1, 1);
			this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
			this.textureView = device.createTextureView(this.texture);
		}
	}
}
