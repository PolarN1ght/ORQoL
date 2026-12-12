package com.orqol.render.gesture;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** 头部（含帽子层）：服务端动作里唯一本来就能看到的那截。 */
public class GestureHead extends GesturePartBase {
	protected final ModelPart head;

	public GestureHead(ModelPart root) {
		super(root);
		this.head = root.getChild("head");
	}

	public static LayerDefinition createLayer() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition root = mesh.getRoot();
		root.addOrReplaceChild("head",
			CubeListBuilder.create().texOffs(0, 0).addBox(-4.0F, -8.0F, -4.0F, 8.0F, 8.0F, 8.0F),
			PartPose.ZERO);
		root.getChild("head").addOrReplaceChild("hat",
			CubeListBuilder.create().texOffs(32, 0)
				.addBox(-4.0F, -8.0F, -4.0F, 8.0F, 8.0F, 8.0F, new CubeDeformation(0.5F)),
			PartPose.ZERO);
		return LayerDefinition.create(mesh, 64, 64);
	}

	@Override
	protected void setupAnim(float yaw, float pitch) {
		this.head.yRot = yaw * (float) (Math.PI / 180.0);
		this.head.xRot = pitch * (float) (Math.PI / 180.0);
	}
}
