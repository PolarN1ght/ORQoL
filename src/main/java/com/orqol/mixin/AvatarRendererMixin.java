package com.orqol.mixin;

import com.orqol.api.OrqolEntity;
import com.orqol.api.OrqolRenderState;
import com.orqol.render.BackSwagLayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AvatarRenderer.class)
public abstract class AvatarRendererMixin {
	@SuppressWarnings({"rawtypes", "unchecked"})
	@Inject(method = "<init>(Lnet/minecraft/client/renderer/entity/EntityRendererProvider$Context;Z)V", at = @At("TAIL"))
	private void orqol$addBackSwagLayer(EntityRendererProvider.Context context, boolean slim, CallbackInfo ci) {
		if (com.orqol.config.OrqolConfig.get().safeMode) {
			return;
		}
		LivingEntityRenderer renderer = (LivingEntityRenderer) (Object) this;
		renderer.addLayer(new BackSwagLayer((RenderLayerParent) this));
		com.orqol.OrQol.LOGGER.info("[ORQoL] back swag layer attached to {}", this.getClass().getSimpleName());
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	@Inject(
		method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
		at = @At("TAIL")
	)
	private void orqol$extractBackItem(Avatar entity, AvatarRenderState state, float partialTick, CallbackInfo ci) {
		try {
			ItemStackRenderState backItemState = ((OrqolRenderState) state).orqol$getBackItemState();
			ItemStack stack = ((OrqolEntity) entity).orqol$getBackItem();
			if (stack == null || stack.isEmpty()) {
				backItemState.clear();
				return;
			}
			Minecraft.getInstance().getItemModelResolver()
				.updateForLiving(backItemState, stack, ItemDisplayContext.HEAD, entity);
		} catch (Throwable t) {
			com.orqol.OrQol.LOGGER.error("[ORQoL] failed to resolve a back item", t);
		}
	}
}
