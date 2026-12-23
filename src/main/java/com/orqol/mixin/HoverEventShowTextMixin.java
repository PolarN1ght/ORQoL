package com.orqol.mixin;

import com.orqol.lang.Lang;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 26.3 的自定义 DialogScreen（乐谱作曲器、宠物列表等）把可读内容放在
 * {@link HoverEvent.ShowText} 的 value 里；可见部分是贴图字形。LF 的组件路径只处理
 * 可见正文，因此这些悬停文本之前没有进入翻译通道。
 *
 * <p>在 value() 的返回点交给 LF 的组件通道，并保留原始组件/样式；点击事件仍在
 * 外层节点，不会被这里改动。
 */
@Mixin(HoverEvent.ShowText.class)
public abstract class HoverEventShowTextMixin {
	@Inject(method = "value", at = @At("RETURN"), cancellable = true)
	private void orqol$translateHoverValue(CallbackInfoReturnable<Component> cir) {
		Component original = cir.getReturnValue();
		Component translated = Lang.translateHoverTextCached(original);
		if (translated != null && translated != original
				&& !translated.getString().equals(original.getString())) {
			cir.setReturnValue(translated);
		}
	}
}
