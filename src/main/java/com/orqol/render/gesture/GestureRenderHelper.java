package com.orqol.render.gesture;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ItemDisplayEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.PlayerHeadBlock;
import org.joml.Vector3f;

import java.util.Map;

/**
 * 把服务端动作系统生成的 {@code item_display}（玩家头颅）改画成玩家模型部件。
 *
 * <p>服务端把「第几截身体」编码进显示实体的 {@code transformation.translation.y}：
 * 每 1024 一档，起点 512。头颅以外的部件客户端是没有模型的，所以之前只看得见头、身体消失。
 * 这里在 extract 阶段识别出来并把身体/四肢换成用玩家皮肤渲染的模型，submit 阶段用模型代替
 * 那个头颅物品来画。识别不到的一律走原路径，不会影响普通展示实体。
 */
public final class GestureRenderHelper {
	private static final com.orqol.util.RetryGuard<ResolvableProfile> skinErrors = new com.orqol.util.RetryGuard<>(1024);

	// Resolve once per extraction, before altering the transform. A broken lookup
	// leaves the original display intact; unrelated profiles keep animating.
	private static PlayerSkin skinFor(ResolvableProfile profile) {
		if (!skinErrors.empty() && skinErrors.blocked(profile)) return null;
		try {
			PlayerSkin skin = Minecraft.getInstance().playerSkinRenderCache().createLookup(profile).get().playerSkin();
			if (skin != null) {
				skinErrors.success(profile);
				return skin;
			}
		} catch (Throwable ignored) {
			// A profile may be temporarily unavailable across resource reloads.
		}
		skinErrors.fail(profile);
		return null;
	}

	private static final double SPACING = 1024.0;
	private static final double ORIGIN = 512.0;
	public static final RenderStateDataKey<GestureRenderData> GESTURE_KEY =
		RenderStateDataKey.create(() -> "orqol:gesture_part");
	public static final RenderStateDataKey<StatuePart> STATUE_KEY =
		RenderStateDataKey.create(() -> "orqol:statue_part");

	private GestureRenderHelper() {
	}

	public static int mapShaderPartToModelId(int shaderPart, boolean slim) {
		return switch (shaderPart) {
			case 2 -> slim ? 8 : 6;
			case 3 -> slim ? 9 : 7;
			case 4 -> 12;
			case 5 -> 4;
			case 6 -> 5;
			default -> -1;
		};
	}

	/** extract 阶段：认出动作部件，并把修正后的变换与模型挂到渲染状态上。 */
	public static boolean extractGestureRenderState(Display.ItemDisplay display,
			ItemDisplayEntityRenderState renderState) {
		Display.ItemDisplay.ItemRenderState itemRenderState = display.itemRenderState();
		if (itemRenderState == null) {
			return false;
		}
		ItemStack stack = itemRenderState.itemStack();
		if (!(stack.getItem() instanceof BlockItem blockItem)
			|| !(blockItem.getBlock() instanceof PlayerHeadBlock)) {
			return false;
		}
		ResolvableProfile profile = stack.get(DataComponents.PROFILE);
		if (profile == null) {
			return false;
		}
		Display.RenderState displayState = renderState.renderState;
		if (displayState == null) {
			return false;
		}
		Transformation transformation =
			displayState.transformation().get(renderState.interpolationProgress);
		float translationY = transformation.translation().y();
		int partIndex = (int) (-((translationY - ORIGIN) / SPACING));
		if (partIndex <= 0) {
			return false;
		}
		int shaderPart = partIndex + 1;
		PlayerSkin skin = skinFor(profile);
		if (skin == null) return false;
		boolean slim = skin.model() == PlayerModelType.SLIM;
		int modelId = mapShaderPartToModelId(shaderPart, slim);
		if (modelId == -1) {
			return false;
		}
		Map<Integer, GesturePartBase> gestureModels = GestureModels.models();
		GesturePartBase gesture = gestureModels.get(modelId);
		if (gesture == null) {
			return false;
		}
		float yCorrection = (float) (partIndex * SPACING);
		Vector3f correctedTranslation = new Vector3f(transformation.translation().x(),
			transformation.translation().y() + yCorrection, transformation.translation().z());
		Transformation corrected = new Transformation(correctedTranslation,
			transformation.leftRotation(), transformation.scale(), transformation.rightRotation());
		renderState.renderState = new Display.RenderState(
			Display.GenericInterpolator.constant(corrected),
			displayState.billboardConstraints(),
			displayState.brightnessOverride(),
			displayState.shadowRadius(),
			displayState.shadowStrength(),
			displayState.glowColorOverride());
		ItemStackRenderState item = renderState.item;
		ItemTransform transform = ItemTransform.NO_TRANSFORM;
		if (item.activeLayerCount > 0 && item.layers.length > 0) {
			transform = item.layers[0].itemTransform;
		}
		renderState.setData(GESTURE_KEY,
			new GestureRenderData(gesture, skin, transform, item.displayContext));
		return true;
	}

	// ── 石像（光影下的命名雕像）────────────────────────────────────────────────
	//
	// 服务端资源包把「玩家雕像」做成 6 个 item_display 的 player_head，部位编号与身体偏移
	// 同时编进 transformation.translation.y：
	//
	//     y = -(8192 + 256*slot) + 身体偏移
	//
	// 资源包的 entity 核心着色器（rig.glsl）认这个编码，把顶点 y 加回 8192+256*slot，
	// 于是部件落在身体偏移处；同时 rigUV 把头颅贴图重映射到对应部位、rigStoneColor 量化成石灰。
	// Iris 换上光影包的核心着色器后这几步全丢，部件留在 -8000 多格，整座雕像消失。
	//
	// 这一段复刻资源包的 rig 管线：位移、部位 UV（由 GestureModels 天然等价）与材质调色板。
	//
	// 槽位同时编码了「部位」和「材质」：部位 = slot % 6，材质 = slot / 6（0～28，共 29 组调色板，
	// 见 StonePalette）。所以补全 29 组色阶即可覆盖服务器所有雕像材质。
	private static final double STONE_START = 8192.0;
	private static final double STONE_SPACING = 256.0;
	/** 每个雕像 6 个部位（头、双臂、身体、双腿）。 */
	private static final int STONE_PARTS = 6;

	/**
	 * 光影下补回石像部件的位置（对应资源包 {@code rigPartIndex} 的位移部分）。
	 *
	 * @return true 表示已把渲染状态里的变换换成了补偿后的版本
	 */
	public static boolean fixStoneStatuePart(Display.ItemDisplay display,
			ItemDisplayEntityRenderState renderState) {
		if (!com.orqol.config.OrqolConfig.get().statueShaderFix
			|| !com.orqol.render.IrisProbe.shadersInUse()) {
			return false;
		}
		Display.ItemDisplay.ItemRenderState itemRenderState = display.itemRenderState();
		if (itemRenderState == null) {
			return false;
		}
		ItemStack stack = itemRenderState.itemStack();
		if (!(stack.getItem() instanceof BlockItem blockItem)
			|| !(blockItem.getBlock() instanceof PlayerHeadBlock)) {
			return false;
		}
		// 只有玩家雕像（带皮肤 profile）才走这套编码；无名装饰头不参与。
		ResolvableProfile profile = stack.get(DataComponents.PROFILE);
		if (profile == null) {
			return false;
		}
		Display.RenderState displayState = renderState.renderState;
		if (displayState == null) {
			return false;
		}
		Transformation transformation =
			displayState.transformation().get(renderState.interpolationProgress);
		float translationY = transformation.translation().y();
		int slot = stoneSlot(transformation);
		if (slot < 0) {
			return false;
		}
		PlayerSkin skin = skinFor(profile);
		if (skin == null) return false;
		float correctedY = (float) (translationY + STONE_START + STONE_SPACING * slot);
		Transformation corrected = new Transformation(
			new Vector3f(transformation.translation().x(), correctedY,
				transformation.translation().z()),
			transformation.leftRotation(), transformation.scale(), transformation.rightRotation());
		renderState.renderState = new Display.RenderState(
			Display.GenericInterpolator.constant(corrected),
			displayState.billboardConstraints(),
			displayState.brightnessOverride(),
			displayState.shadowRadius(),
			displayState.shadowStrength(),
			displayState.glowColorOverride());
		// 记下部位、材质与皮肤来源，submit 阶段改用玩家模型部件画（见 submitStoneStatuePart）。
		int part = slot % STONE_PARTS;
		int palette = Math.min(slot / STONE_PARTS,
			com.orqol.render.statue.StonePalette.PALETTE_COUNT - 1);
		renderState.setData(STATUE_KEY, new StatuePart(part, palette, skin));
		return true;
	}

	/**
	 * 石像部件绘制：用玩家模型部件代替资源包那套「头颅立方体 + 着色器改形/改 UV」。
	 *
	 * <p>为什么等价：资源包的 {@code rigUV()} 把头颅 UV 重映射到该部位在皮肤上的区域，结果正好是
	 * 标准玩家模型 UV；所以用 {@link GestureModels} 的部件 + 原始皮肤贴图，形状与贴图都对。
	 * 材质由 {@link com.orqol.render.statue.StoneTextureCache} 按槽位推出的调色板烘焙。
	 *
	 * @return false 表示已接管，调用方应取消原渲染
	 */
	public static boolean submitStoneStatuePart(ItemDisplayEntityRenderState renderState,
			PoseStack poseStack, SubmitNodeCollector collector, int packedLight) {
		StatuePart data = renderState.getData(STATUE_KEY);
		if (data == null) {
			return true;
		}
		PlayerSkin skin = data.skin();
		boolean slim = skin.model() == PlayerModelType.SLIM;
		int modelId = statueModelId(data.part(), slim);
		GesturePartBase part = modelId == -1 ? null : GestureModels.models().get(modelId);
		if (part == null) {
			return true;
		}
		Identifier texture = com.orqol.render.statue.StoneTextureCache.stone(
			skin.body().texturePath(), data.palette());
		if (texture == null) return true;
		ItemStackRenderState item = renderState.item;
		ItemTransform original = ItemTransform.NO_TRANSFORM;
		if (item.activeLayerCount > 0 && item.layers.length > 0) {
			original = item.layers[0].itemTransform;
		}
		poseStack.pushPose();
		poseStack.rotate(Axis.YP.rotation((float) Math.PI));
		// 资源包把头颅立方体压成四肢用的正是统一 0.9375（8px→7.5px、12→11.25、4→3.75），
		// 所以这里也必须乘 0.9375，否则比无光影时整体偏大几像素。
		new ItemTransform(original.rotation(), original.translation(),
			new Vector3f(0.9375F, 0.9375F, 0.9375F)).apply(item.displayContext.leftHand(), poseStack.last());
		part.submit(texture, poseStack, collector, packedLight,
			OverlayTexture.NO_OVERLAY, renderState.outlineColor);
		poseStack.popPose();
		return false;
	}

	/** 雕像部位（0 头、1 右臂、2 左臂、3 身体、4 右腿、5 左腿）→ 玩家模型部件编号。 */
	private static int statueModelId(int part, boolean slim) {
		return switch (part) {
			case 0 -> 13;
			case 1 -> slim ? 8 : 6;
			case 2 -> slim ? 9 : 7;
			case 3 -> 12;
			case 4 -> 4;
			case 5 -> 5;
			default -> -1;
		};
	}

	/** 石像部件：部位 + 材质调色板 + 皮肤来源。 */
	public record StatuePart(int part, int palette, PlayerSkin skin) {
	}

	/**
	 * 石像槽位：编码在 {@code translation.y} 里，`slot = round((-y - 8192) / 256)`。
	 *
	 * <p>槽位同时编码部位与材质：{@code 部位 = slot % 6}、{@code 材质 = slot / 6}，
	 * 材质上限 {@code StonePalette.PALETTE_COUNT}（29）。与手勢帶不重叠（判定见 {@code -y > 8192-128}）。
	 *
	 * @return 槽位；不属于石像带时返回 -1
	 */
	public static int stoneSlot(Transformation transformation) {
		float y = transformation.translation().y();
		if (-y <= STONE_START - 0.5 * STONE_SPACING) {
			return -1;
		}
		int slot = (int) Math.floor((-y - STONE_START) / STONE_SPACING + 0.5);
		return slot >= 0 && slot < STONE_PARTS * com.orqol.render.statue.StonePalette.PALETTE_COUNT
			? slot : -1;
	}

	/** submit 阶段：用模型替掉那个头颅；返回 false 表示已处理，调用方应取消原渲染。 */
	public static boolean submitGestureRenderState(ItemDisplayEntityRenderState renderState,
			PoseStack poseStack, SubmitNodeCollector collector, int packedLight) {
		GestureRenderData data = renderState.getData(GESTURE_KEY);
		if (data == null) {
			return true;
		}
		poseStack.pushPose();
		com.orqol.config.OrqolConfig cfg = com.orqol.config.OrqolConfig.get();
		poseStack.translate(cfg.gestureOffsetX, cfg.gestureOffsetY, cfg.gestureOffsetZ);
		if (cfg.gestureScale > 0.05 && Math.abs(cfg.gestureScale - 1.0) > 1.0E-4) {
			float scale = (float) cfg.gestureScale;
			poseStack.scale(scale, scale, scale);
		}
		poseStack.rotate(Axis.YP.rotation((float) Math.PI));
		ItemTransform original = data.transform();
		ItemTransform scaled = new ItemTransform(original.rotation(), original.translation(),
			new Vector3f(0.9375F, 0.9375F, 0.9375F));
		scaled.apply(data.displayContext().leftHand(), poseStack.last());
		Identifier texture = data.skin().body().texturePath();
		data.gesture().submit(texture, poseStack, collector, packedLight,
			OverlayTexture.NO_OVERLAY, renderState.outlineColor);
		poseStack.popPose();
		return false;
	}

	public record GestureRenderData(GesturePartBase gesture, PlayerSkin skin,
			ItemTransform transform, ItemDisplayContext displayContext) {
	}
}
