package com.orqol.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** BSL 8.2.09p2 uses integer literals with a float entity ID. AMD OpenGL rejects the mixed max overload. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.opengl.GlShaderBindings", remap = false)
public abstract class IrisBslEntityMixin {
	@ModifyArg(method = "<init>", index = 1, require = 0, at = @At(value = "INVOKE",
			target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;glShaderSource(ILjava/lang/String;)V"))
	private String orqol$floatBlockId(String source) {
		// Iris keeps mc_Entity for synthetic vertices and creates iris_Entity for terrain.
		if (!source.contains("int blockID = int(mod(max(")) return source;
		if (source.contains("const vec4 mc_Entity = vec4(")) {
			source = source.replace("int blockID = int(mod(max(mc_Entity.x - 10000, 0), 10000));",
					"int blockID = int(mod(max(mc_Entity.x - 10000.0, 0.0), 10000.0));");
		}
		if (source.contains("vec4 iris_Entity = vec4(")) {
			source = source.replace("int blockID = int(mod(max(iris_Entity.x - 10000, 0), 10000));",
					"int blockID = int(mod(max(iris_Entity.x - 10000.0, 0.0), 10000.0));");
		}
		return source;
	}
}
