package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.orqol.render.finish.FinishAtlasPadding;
import net.minecraft.client.Minecraft;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.Resource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Both the server item shader and the Iris bake include this library. */
@Mixin(ShaderManager.class)
public abstract class FinishAtlasPaddingMixin {
	@ModifyExpressionValue(method = "loadInclude", require = 0, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/packs/resources/Resource;readAllAsString()Ljava/lang/String;"))
	private static String orqol$alignBlueFinish(String source, Identifier id, Resource resource) {
		if (!id.getPath().equals("shaders/include/finishes.glsl") || !id.getNamespace().equals("minecraft")) return source;
		var client = Minecraft.getInstance();
		if (client == null || client.options == null
				|| client.options.textureFiltering().get() != TextureFilteringMethod.ANISOTROPIC) return source;
		int bits = client.options.maxAnisotropyBit().get();
		if (bits <= 1) return source;
		// Leave future packs with a corrected origin or a different layout alone.
		try {
			var atlas = resource.source().getResource(PackType.CLIENT_RESOURCES,
					Identifier.withDefaultNamespace("shaders/include/finish_atlas.glsl"));
			if (atlas == null) return source;
			try (var stream = atlas.get()) {
				String declaration = new String(stream.readNBytes(256), StandardCharsets.UTF_8);
				return FinishAtlasPadding.align(source, declaration, bits);
			}
		} catch (IOException | RuntimeException ignored) {
			return source;
		}
	}
}
