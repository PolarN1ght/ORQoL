package com.orqol.render.gesture;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** 一条腿 + 裤腿层。 */
public class GestureLeg extends GesturePartBase {
	protected final ModelPart leg;
	protected final ModelPart pants;

	public GestureLeg(ModelPart root) {
		super(root);
		this.leg = root.getChild("leg");
		this.pants = root.getChild("pants");
	}

	public static LayerDefinition createLayer(boolean right) {
		// 右腿 (0,16)/(0,32)，左腿 (16,48)/(0,48) —— 皮肤上并不是对称摆放。
		int legU = right ? 0 : 16;
		int legV = right ? 16 : 48;
		int pantsU = right ? 0 : 0;
		int pantsV = right ? 32 : 48;
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition root = mesh.getRoot();
		root.addOrReplaceChild("leg",
			CubeListBuilder.create().texOffs(legU, legV)
				.addBox(-2.0F, -8.0F, -2.0F, 4.0F, 12.0F, 4.0F, CubeDeformation.NONE),
			PartPose.ZERO);
		root.addOrReplaceChild("pants",
			CubeListBuilder.create().texOffs(pantsU, pantsV)
				.addBox(-2.0F, -8.0F, -2.0F, 4.0F, 12.0F, 4.0F, new CubeDeformation(0.25F)),
			PartPose.ZERO);
		return LayerDefinition.create(mesh, 64, 64);
	}

	@Override
	protected void setupAnim(float yaw, float pitch) {
		this.leg.yRot = yaw * (float) (Math.PI / 180.0);
		this.leg.xRot = pitch * (float) (Math.PI / 180.0);
		copyPartPose(this.leg, this.pants);
	}
}
