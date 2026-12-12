package com.orqol.render;

import com.orqol.api.OrqolRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;

/**
 * Renders the Origin Realms "back swag" cosmetic flush against the player's back.
 *
 * <p>The transform chain matches the original Origins Enhanced implementation: translate into the
 * body model part, drop back by 2.075 model pixels, rotate around Y by 180 degrees, then mirror and
 * scale by 0.625.
 */
public class BackSwagLayer extends RenderLayer<AvatarRenderState, PlayerModel> {
	private static boolean disabledByError;

	public BackSwagLayer(RenderLayerParent<AvatarRenderState, PlayerModel> parent) {
		super(parent);
	}

	@Override
	public void submit(PoseStack poseStack, SubmitNodeCollector collector, int packedLight, AvatarRenderState state, float yRot, float xRot) {
		if (disabledByError) {
			return;
		}
		try {
			submitBackItem(poseStack, collector, packedLight, state);
		} catch (Throwable t) {
			// A cosmetic layer must never break rendering of the entity.
			disabledByError = true;
			com.orqol.OrQol.LOGGER.error("[ORQoL] back swag layer disabled after an error", t);
		}
	}

	private void submitBackItem(PoseStack poseStack, SubmitNodeCollector collector, int packedLight, AvatarRenderState state) {
		ItemStackRenderState backItem = ((OrqolRenderState) state).orqol$getBackItemState();
		if (backItem == null || backItem.isEmpty()) {
			return;
		}

		poseStack.pushPose();
		this.getParentModel().body.translateAndRotate(poseStack);
		poseStack.translate(0.0D, -2.075D, 0.0D);
		poseStack.rotateDegrees(Axis.YP, 180.0F);
		poseStack.scale(0.625F, -0.625F, -0.625F);
		backItem.submit(poseStack, collector, packedLight, OverlayTexture.NO_OVERLAY, state.outlineColor);
		poseStack.popPose();
	}
}
