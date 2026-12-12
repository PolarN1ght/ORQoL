package com.orqol.render.gesture;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Unit;

/**
 * 服务器「动作/表情」系统的一截身体部件。
 *
 * <p>原理（从 Origins Enhanced 的实现里读出来的）：服务端播动作时并不动玩家的真实模型，而是
 * 在你位置上生成若干 {@code item_display}，每格是一个「玩家头颅」物品，靠 {@code transformation}
 * 的 Y 平移量编码部件编号（0 背景 / 1024 一档）。客户端只把头颅当物品画出来，于是看起来只有头、
 * 身体全没了。这里把这几个显示实体改写成一个真正的玩家模型部件（用玩家皮肤渲染），
 * 身体、手臂、腿就回来了。
 */
public abstract class GesturePartBase extends Model<Unit> {
	public GesturePartBase(ModelPart root) {
		super(root, RenderTypes::entityTranslucent);
	}

	protected abstract void setupAnim(float yaw, float pitch);

	/**
	 * 只会用到这一组角度：绕 Y 转 180°（模型面朝 +Z，翻转后与玩家朝向一致），俯仰为 0。
	 *
	 * <p>移植时这里一度写成了 (0, 180)，等于把每个部件往前翻 180°，皮肤贴图看着就会错位。
	 */
	@Override
	public void setupAnim(Unit unit) {
		setupAnim(180.0F, 0.0F);
	}

	public void submit(Identifier texture, PoseStack poseStack, SubmitNodeCollector collector,
			int packedLight, int packedOverlay, int outlineColor) {
		poseStack.pushPose();
		poseStack.translate(0.5, 0.0, 0.5);
		poseStack.scale(-1.0F, -1.0F, 1.0F);
		RenderType renderType = this.renderType(texture);
		collector.submitModel(this, Unit.INSTANCE, poseStack, renderType, packedLight, packedOverlay,
			outlineColor);
		poseStack.popPose();
	}

	protected static void copyPartPose(ModelPart source, ModelPart target) {
		target.x = source.x;
		target.y = source.y;
		target.z = source.z;
		target.xRot = source.xRot;
		target.yRot = source.yRot;
		target.zRot = source.zRot;
		target.xScale = source.xScale;
		target.yScale = source.yScale;
		target.zScale = source.zScale;
	}
}
