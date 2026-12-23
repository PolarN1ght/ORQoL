package com.orqol.mixin;

import com.linguafranca.Channel;
import com.linguafranca.TextTranslator;
import com.orqol.render.sign.SignTranslator;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.entity.SignText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 木牌的渲染层翻译：只在 {@link SignText#getRenderMessages} 上换返回值。
 *
 * <p>{@code SignText.messages} 一个字节都不改，所以编辑界面、保存、点击命令全部不受影响；
 * 同时绕开原版「第一次调用后把英文序列缓存住」的行为。
 *
 * <p>{@code require = 0}：方法签名变化时只失去木牌翻译，不崩游戏。
 */
@Mixin(SignText.class)
public abstract class SignTextTranslateMixin {
	@Inject(
		method = "getRenderMessages(ZLjava/util/function/Function;)[Lnet/minecraft/util/FormattedCharSequence;",
		at = @At("HEAD"),
		cancellable = true,
		require = 0
	)
	private void orqol$translateSign(boolean filtered,
			java.util.function.Function<Component, FormattedCharSequence> converter,
			CallbackInfoReturnable<FormattedCharSequence[]> cir) {
		FormattedCharSequence[] translated = TextTranslator.withChannel(Channel.SIGN,
			() -> SignTranslator.translate((SignText) (Object) this, converter, filtered));
		if (translated != null) {
			cir.setReturnValue(translated);
		}
	}
}
