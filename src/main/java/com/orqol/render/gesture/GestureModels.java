package com.orqol.render.gesture;

import com.orqol.OrQol;
import net.fabricmc.fabric.api.client.rendering.v1.ModelLayerRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * 动作部件的模型与层注册。
 *
 * <p>编号沿用服务端 {@code transformation} 里的约定（{@code 12} 身体、{@code 13} 头、
 * {@code 4/5} 腿、{@code 6/7} 手臂宽版、{@code 8/9} 手臂细版），手臂按玩家皮肤判断粗细。
 */
public final class GestureModels {
	public static final ModelLayerLocation HEAD = location("gesture_head");
	public static final ModelLayerLocation BODY = location("gesture_body");
	public static final ModelLayerLocation LEFT_ARM_SLIM = location("gesture_left_arm_slim");
	public static final ModelLayerLocation LEFT_ARM = location("gesture_left_arm");
	public static final ModelLayerLocation RIGHT_ARM_SLIM = location("gesture_right_arm_slim");
	public static final ModelLayerLocation RIGHT_ARM = location("gesture_right_arm");
	public static final ModelLayerLocation LEFT_LEG = location("gesture_left_leg");
	public static final ModelLayerLocation RIGHT_LEG = location("gesture_right_leg");

	private static Map<Integer, GesturePartBase> models = Map.of();
	private static Object bakedFor;

	private GestureModels() {
	}

	private static ModelLayerLocation location(String id) {
		return new ModelLayerLocation(Identifier.fromNamespaceAndPath(OrQol.MOD_ID, id), "main");
	}

	public static void register() {
		ModelLayerRegistry.registerModelLayer(HEAD, GestureHead::createLayer);
		ModelLayerRegistry.registerModelLayer(BODY, GestureBody::createLayer);
		ModelLayerRegistry.registerModelLayer(LEFT_ARM_SLIM, () -> GestureArm.createLayer(false, true));
		ModelLayerRegistry.registerModelLayer(LEFT_ARM, () -> GestureArm.createLayer(false, false));
		ModelLayerRegistry.registerModelLayer(RIGHT_ARM_SLIM, () -> GestureArm.createLayer(true, true));
		ModelLayerRegistry.registerModelLayer(RIGHT_ARM, () -> GestureArm.createLayer(true, false));
		ModelLayerRegistry.registerModelLayer(LEFT_LEG, () -> GestureLeg.createLayer(false));
		ModelLayerRegistry.registerModelLayer(RIGHT_LEG, () -> GestureLeg.createLayer(true));
	}

	/** 按当前模型集烘焙一次；资源包重载会换掉模型集，这里跟着重建。 */
	public static Map<Integer, GesturePartBase> models() {
		var modelSet = Minecraft.getInstance().getEntityModels();
		if (bakedFor == modelSet && !models.isEmpty()) {
			return models;
		}
		bakedFor = modelSet;
		Map<Integer, GesturePartBase> map = new HashMap<>();
		map.put(13, new GestureHead(bake(modelSet, HEAD)));
		map.put(12, new GestureBody(bake(modelSet, BODY)));
		map.put(9, new GestureArm(bake(modelSet, LEFT_ARM_SLIM)));
		map.put(8, new GestureArm(bake(modelSet, RIGHT_ARM_SLIM)));
		map.put(7, new GestureArm(bake(modelSet, LEFT_ARM)));
		map.put(6, new GestureArm(bake(modelSet, RIGHT_ARM)));
		map.put(5, new GestureLeg(bake(modelSet, LEFT_LEG)));
		map.put(4, new GestureLeg(bake(modelSet, RIGHT_LEG)));
		models = map;
		return map;
	}

	private static ModelPart bake(net.minecraft.client.model.geom.EntityModelSet set, ModelLayerLocation loc) {
		return set.bakeLayer(loc);
	}

	public static void invalidate() {
		bakedFor = null;
		models = Map.of();
	}
}
