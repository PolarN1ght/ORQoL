package com.orqol.render.gesture;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** 一条手臂 + 袖子层；slim=true 是 Alex 的 3 像素手臂。 */
public class GestureArm extends GesturePartBase {
	protected final ModelPart arm;
	protected final ModelPart sleeve;

	public GestureArm(ModelPart root) {
		super(root);
		this.arm = root.getChild("arm");
		this.sleeve = root.getChild("sleeve");
	}

	public static LayerDefinition createLayer(boolean right, boolean slim) {
		float halfWidth = slim ? 1.5F : 2.0F;
		// 玩家皮肤上左右手不在对称位置：右手 (40,16)/(40,32)，左手 (32,48)/(48,48)。
		int armU = right ? 40 : 32;
		int armV = right ? 16 : 48;
		int sleeveU = right ? 40 : 48;
		int sleeveV = right ? 32 : 48;
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition root = mesh.getRoot();
		root.addOrReplaceChild("arm",
			CubeListBuilder.create().texOffs(armU, armV)
				.addBox(-halfWidth, -8.0F, -2.0F, halfWidth * 2.0F, 12.0F, 4.0F, CubeDeformation.NONE),
			PartPose.ZERO);
		root.addOrReplaceChild("sleeve",
			CubeListBuilder.create().texOffs(sleeveU, sleeveV)
				.addBox(-halfWidth, -8.0F, -2.0F, halfWidth * 2.0F, 12.0F, 4.0F,
					new CubeDeformation(0.25F)),
			PartPose.ZERO);
		return LayerDefinition.create(mesh, 64, 64);
	}

	@Override
	protected void setupAnim(float yaw, float pitch) {
		this.arm.yRot = yaw * (float) (Math.PI / 180.0);
		this.arm.xRot = pitch * (float) (Math.PI / 180.0);
		copyPartPose(this.arm, this.sleeve);
	}
}
