package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.NativeImage;
import com.orqol.lang.PackGlyphs;
import com.orqol.lang.ServerPackLanguage;
import net.minecraft.client.gui.font.providers.BitmapProvider;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BitmapProvider.Definition.class)
abstract class PackGlyphLabelsMixin {
	// A separate optional UI pack contains a Chinese boss title. Resolve the underlying
	// server sprite without changing resource pack order or copying any asset into the mod.
	@WrapOperation(method = "load", require = 0, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/packs/resources/ResourceManager;open(Lnet/minecraft/resources/Identifier;)Ljava/io/InputStream;"))
	private java.io.InputStream orqol$keepTitle(ResourceManager manager, Identifier id,
			Operation<java.io.InputStream> original) throws java.io.IOException {
		String path = id.getPath();
		if ((path.equals("textures/custom_ui/dungeons/boss_title.png")
				|| path.startsWith("textures/custom_ui/blight_titles/") || path.startsWith("textures/custom_ui/rank_"))
				&& id.getNamespace().equals("minecraft") && PackGlyphs.isServerUi(manager)) {
			var stack = manager.getResourceStack(id);
			if (stack.size() > 1 && ServerPackLanguage.isUiPack(stack.getLast().sourcePackId())) {
				for (int i = stack.size() - 2; i >= 0; i--) {
					var entry = stack.get(i);
					if (!ServerPackLanguage.isUiPack(entry.sourcePackId())) {
						try { return entry.open(); } catch (java.io.IOException unavailable) { break; }
					}
				}
			}
		}
		return original.call(manager, id);
	}

	@ModifyExpressionValue(method = "load", require = 0, at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/platform/NativeImage;read(Ljava/io/InputStream;)Lcom/mojang/blaze3d/platform/NativeImage;"))
	private NativeImage orqol$localizedLabel(NativeImage image, ResourceManager manager) {
		PackGlyphs.localize(((BitmapProvider.Definition) (Object) this).file(), image, manager);
		return image;
	}
}

