package com.orqol.mixin;

import com.linguafranca.Channel;
import com.linguafranca.TextTranslator;
import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import com.linguafranca.BossBarOverlay;
import net.minecraft.network.chat.Component;
import net.minecraft.world.BossEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Translates the boss bar title when it is read (every frame) rather than when it is set, so
 * toggling the translation on or off takes effect immediately on zone names.
 *
 * <p>例外：Origin Realms 的胶囊用 {@code boss_bar_1/2/3} 位图字体画（字形被抬高 3–5 像素）。
 * 这种名称交给 {@link BossBarOverlay} 在绘制层做「掩码 + 基线补偿」，这里就不再整串替换，
 * 否则中文会按默认 ascent 画在原坐标、在胶囊里下坠。
 */
@Mixin(BossEvent.class)
public abstract class BossEventTranslateMixin {
	@Inject(method = "getName", at = @At("RETURN"), cancellable = true)
	private void orqol$translateName(CallbackInfoReturnable<Component> cir) {
		Component original = cir.getReturnValue();
		if (original == null) {
			return;
		}
		Component scrubbed = com.orqol.stash.ChatFeatures.scrubBossName(original);
		if (scrubbed != original) {
			cir.setReturnValue(scrubbed);
		}
		OrqolConfig config = OrqolConfig.get();
		if (config != null && config.translationEnabled() && BossBarOverlay.containsBossBarFont(scrubbed)) {
			return;
		}
		Component labelled = com.orqol.lang.HudText.boss(scrubbed);
		if (labelled != scrubbed) {
			cir.setReturnValue(labelled);
			return;
		}
		Component translated = TextTranslator.withChannel(Channel.BOSS_BAR,
			() -> Lang.translate(scrubbed));
		if (translated != scrubbed) {
			cir.setReturnValue(translated);
		}
	}
}
