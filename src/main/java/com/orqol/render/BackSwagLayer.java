package com.orqol.render;

import com.orqol.api.OrqolRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.AABB;

/**
 * Renders the Origin Realms "back swag" cosmetic flush against the player's back.
 *
 * <p>The transform chain matches the original Origins Enhanced implementation: translate into the
 * body model part, drop back by 2.075 model pixels, rotate around Y by 180 degrees, then mirror and
 * scale by 0.625.
 */
public class BackSwagLayer extends RenderLayer<AvatarRenderState, PlayerModel> {
	static final RenderStateDataKey<Balloon> BALLOON = RenderStateDataKey.create(() -> "orqol:try_on_balloon");

	// Frame the avatar and balloon together. Keep the pack's wearable scale, with limits for
	// models built as small GUI props and oversized display entities. Long trains face sideways.
	record Balloon(float scale, float yaw, float pitch, float x, float y, float width, float height) {
		static Balloon frame(AABB box, float age, boolean segmented) {
			double w = box.getXsize(), h = box.getYsize(), d = box.getZsize();
			double length = Math.max(.1, Math.max(h, Math.max(w, d)));
			float scale = (float) (Math.clamp(length * .625, 2.05, 4.2) / length);
			boolean longBody = d > h && (d > w * 1.2 || segmented);
			float yaw = longBody ? 110 : 158;
			// Look down onto broad, flat models (kites, rays and birds) so they don't read as a line.
			float pitch = h < Math.min(w, d) * .63 ? (longBody ? -36 : -54) : 0;
			double tilt = Math.toRadians(Math.abs(pitch));
			double turn = Math.toRadians(yaw);
			double depth = d * Math.cos(tilt) + h * Math.sin(tilt);
			float span = (float) ((w * Math.abs(Math.cos(turn)) + depth * Math.abs(Math.sin(turn))) * scale);
			float rise = (float) ((h * Math.cos(tilt) + d * Math.sin(tilt)) * scale);
			float x = .55f + span * .42f;
			float bob = .07f * (float) Math.sin(age * .09);
			return new Balloon(scale, yaw, pitch, x, 2.25f + rise / 2 + bob, .65f + x + span / 2, 2.5f + rise);
		}
	}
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
		try {
			this.getParentModel().body.translateAndRotate(poseStack);
			var balloon = state.getData(BALLOON);
			if (balloon != null) {
				var center = backItem.getModelBoundingBox().getCenter();
				float scale = balloon.scale();
				poseStack.rotateDegrees(Axis.YP, 180 - state.bodyRot);
				poseStack.translate(balloon.x(), 1.5 - balloon.y(), 0);
				poseStack.scale(scale, -scale, -scale);
				poseStack.rotateDegrees(Axis.YP, balloon.yaw());
				poseStack.rotateDegrees(Axis.XP, balloon.pitch());
				poseStack.translate(-center.x, -center.y, -center.z);
			} else {
				poseStack.translate(0.0D, -2.075D, 0.0D);
				poseStack.rotateDegrees(Axis.YP, 180.0F);
				poseStack.scale(0.625F, -0.625F, -0.625F);
			}
			backItem.submit(poseStack, collector, packedLight, OverlayTexture.NO_OVERLAY, state.outlineColor);
		} finally {
			poseStack.popPose();
		}
	}
}
