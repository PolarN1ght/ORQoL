package com.orqol.mixin;

import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 世界浮空字的渲染钩子：**已停用**。
 *
 * <p>早先这里会把 render state 里的文本整块换成译文，再用反射调用 {@code splitLines}
 * 重建 {@code cachedInfo}。这条路有两个致命问题：
 * <ul>
 *   <li>整块替换会把图标字形行一起重建，服务端像素字体对不上 → 整段消失；</li>
 *   <li>反射重建失败时 {@code textRenderState} 与 {@code cachedInfo} 不一致 → 什么都不画。</li>
 * </ul>
 *
 * <p>翻译改到 {@code Display.TextDisplay#getText} 里**按行**做（见 {@code TextDisplayTranslateMixin}），
 * 渲染状态由原版自己构建，这里保持空注入。类仍注册在 mixin 清单里，避免清单与代码结构来回变动。
 */
@Mixin(targets = "net.minecraft.client.renderer.entity.DisplayRenderer$TextDisplayRenderer")
public abstract class TextDisplayRendererMixin {
	@Inject(
			method = "extractRenderState(Lnet/minecraft/world/entity/Display$TextDisplay;Lnet/minecraft/client/renderer/entity/state/TextDisplayEntityRenderState;F)V",
			at = @At("TAIL"), require = 0)
	private void orqol$afterExtract(net.minecraft.world.entity.Display.TextDisplay entity,
									net.minecraft.client.renderer.entity.state.TextDisplayEntityRenderState state,
									float partial,
									CallbackInfo ci) {
		// 性能探针只在 perf-probe 里启用；关闭时只是一次 volatile 读。
		// 刻意留空：译文已在 getText 阶段按行完成，渲染状态交给原版构建。
		Component ignored = null;
	}
}
