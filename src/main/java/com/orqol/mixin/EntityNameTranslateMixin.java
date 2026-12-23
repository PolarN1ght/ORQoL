package com.orqol.mixin;

import com.orqol.lang.Lang;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 实体自定义名（主城展示架的「价格 / 折扣 / 点击购买」就是盔甲架的名字）。
 *
 * <p>名字牌文本由实体渲染器直接取组件，不经过 GUI 绘制钩子，也不会写回同步数据，
 * 所以在取值处翻译：词典 + 句式 + 叠加词典，未命中原样返回。
 */
@Mixin(Entity.class)
public abstract class EntityNameTranslateMixin {

	@Inject(method = "getDisplayName", at = @At("RETURN"), cancellable = true, require = 0)
	private void orqol$translateDisplayName(CallbackInfoReturnable<Component> cir) {
		orqol$translateName(cir);
	}

	@Inject(method = "getName", at = @At("RETURN"), cancellable = true, require = 0)
	private void orqol$translateName2(CallbackInfoReturnable<Component> cir) {
		orqol$translateName(cir);
	}

	private void orqol$translateName(CallbackInfoReturnable<Component> cir) {
		// 玩家名下连着头像/段位字形，且名字本身是玩家名，一律不翻。
		if ((Object) this instanceof net.minecraft.world.entity.player.Player) {
			return;
		}
		Component name = cir.getReturnValue();
		if (name == null) {
			return;
		}
		// 名字牌每帧每实体都会问一次：走记忆版，同一 Component 只真正翻译一次（== 短路）。
			Component translated = Lang.translateHologramCached(name);
			if (translated != null && translated != name) {
				cir.setReturnValue(translated);
			}
	}

	@Inject(method = "getCustomName", at = @At("RETURN"), cancellable = true, require = 0)
	private void orqol$translateCustomName(CallbackInfoReturnable<Component> cir) {
		if ((Object) this instanceof net.minecraft.world.entity.player.Player) {
			return;
		}
		Component name = cir.getReturnValue();
		if (name == null) {
			return;
		}
		// 名字牌每帧每实体都会问一次：走记忆版，同一 Component 只真正翻译一次（== 短路）。
			Component translated = Lang.translateHologramCached(name);
			if (translated != null && translated != name) {
				cir.setReturnValue(translated);
			}
	}
}
