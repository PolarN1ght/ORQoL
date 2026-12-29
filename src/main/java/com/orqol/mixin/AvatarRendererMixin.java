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
	@org.spongepowered.asm.mixin.Unique
	private final com.orqol.util.RetryGuard<Object> orqol$backErrors = new com.orqol.util.RetryGuard<>(1024);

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
		Object key = entity == null ? this : entity.getUUID();
		ItemStackRenderState backItemState = null;
		try {
			if (!orqol$backErrors.empty() && orqol$backErrors.blocked(key)) return;
			backItemState = ((OrqolRenderState) state).orqol$getBackItemState();
			backItemState.clear();
			ItemStack stack = ((OrqolEntity) entity).orqol$getBackItem();
			orqol$backErrors.success(key);
			if (stack == null || stack.isEmpty()) return;
			// A replacement stack from the server is a fresh opportunity to resolve.
			key = stack;
			if (!orqol$backErrors.empty() && orqol$backErrors.blocked(key)) return;
			Minecraft.getInstance().getItemModelResolver()
				.updateForLiving(backItemState, stack, ItemDisplayContext.HEAD, entity);
			orqol$backErrors.success(key);
		} catch (Throwable t) {
			if (orqol$backErrors.fail(key)) {
				com.orqol.OrQol.LOGGER.error("[ORQoL] failed to resolve a back item", t);
			}
			if (backItemState != null) backItemState.clear();
		}
	}
}
