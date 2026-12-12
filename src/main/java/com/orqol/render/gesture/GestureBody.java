package com.orqol.render.gesture;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** 躯干 + 外套层。 */
public class GestureBody extends GesturePartBase {
	private final ModelPart body;
	private final ModelPart jacket;

	public GestureBody(ModelPart root) {
		super(root);
		this.body = root.getChild("body");
		this.jacket = root.getChild("jacket");
	}

	public static LayerDefinition createLayer() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition root = mesh.getRoot();
		root.addOrReplaceChild("body",
			CubeListBuilder.create().texOffs(16, 16).addBox(-4.0F, -8.0F, -2.0F, 8.0F, 12.0F, 4.0F),
			PartPose.ZERO);
		root.addOrReplaceChild("jacket",
			CubeListBuilder.create().texOffs(16, 32)
				.addBox(-4.0F, -8.0F, -2.0F, 8.0F, 12.0F, 4.0F, new CubeDeformation(0.25F)),
			PartPose.ZERO);
		return LayerDefinition.create(mesh, 64, 64);
	}

	@Override
	protected void setupAnim(float yaw, float pitch) {
		this.body.yRot = yaw * (float) (Math.PI / 180.0);
		this.body.xRot = pitch * (float) (Math.PI / 180.0);
		copyPartPose(this.body, this.jacket);
	}
}
