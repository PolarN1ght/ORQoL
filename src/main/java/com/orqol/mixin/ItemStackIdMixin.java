package com.orqol.mixin;

import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.config.OrqolConfig;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * tooltip 里的物品 id 换成 OR 的真实 id。
 *
 * <p>服务器的自定义物品本体都是 {@code minecraft:paper} / {@code minecraft:firework_star} 之类，
 * 隐藏 tooltip（F3+H）后原版会显示底子物品的 id，看不出它到底是什么；这里改成 Polymer id。
 */
@Mixin(ItemStack.class)
public abstract class ItemStackIdMixin {
	@Redirect(require = 0, method = "addDetailsToTooltip", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/resources/Identifier;toString()Ljava/lang/String;"))
	private String orqol$customItemId(Identifier identifier) {
		String fallback = identifier.toString();
		if (!OrqolConfig.get().customItemIds || !com.orqol.blocks.OrqolGate.isOriginRealms()) {
			return fallback;
		}
		String polymer = CustomBlockItemPredictor.polymerId((ItemStack) (Object) this);
		return polymer == null ? fallback : polymer;
	}
}
