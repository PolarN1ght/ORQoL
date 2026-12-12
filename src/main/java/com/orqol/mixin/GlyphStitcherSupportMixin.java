package com.orqol.mixin;

import com.orqol.config.OrqolConfig;
import com.orqol.font.LargeGlyphSupport;
import com.mojang.blaze3d.font.GlyphBitmap;
import com.mojang.blaze3d.font.GlyphInfo;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.font.GlyphStitcher;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 大字形独立纹理的接入点（移植 lingua-franca 的 {@code GlyphStitcherMixin}）。
 *
 * <p>{@code FontTexture} 的图集上限是 256×256；超过它的位图字形在 {@code stitch} 阶段被这里截走，
 * 改走专用纹理。开关关闭或字形不大时只多一次配置读 + 两次尺寸比较。
 */
@Mixin(GlyphStitcher.class)
public abstract class GlyphStitcherSupportMixin {
	@Shadow
	@Final
	private TextureManager textureManager;

	@Shadow
	@Final
	private Identifier texturePrefix;

	@Unique
	private final List<Identifier> orqol$largeTextureIds = new ArrayList<>();

	@Inject(method = "stitch", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$stitchLargeGlyph(GlyphInfo info, GlyphBitmap bitmap,
			CallbackInfoReturnable<BakedSheetGlyph> cir) {
		if (bitmap == null) {
			return;
		}
		OrqolConfig config = OrqolConfig.get();
		if (config != null && !config.largeGlyphs) {
			return;
		}
		if (!LargeGlyphSupport.needsLargeTexture(bitmap.getPixelWidth(), bitmap.getPixelHeight())) {
			return;
		}
		BakedSheetGlyph baked = LargeGlyphSupport.stitchLarge(this.textureManager,
			this.texturePrefix, this.orqol$largeTextureIds, info, bitmap);
		if (baked != null) {
			cir.setReturnValue(baked);
		}
	}

	@Inject(method = "reset", at = @At("TAIL"), require = 0)
	private void orqol$releaseLargeGlyphs(CallbackInfo ci) {
		LargeGlyphSupport.releaseAll(this.textureManager, this.orqol$largeTextureIds);
	}
}
