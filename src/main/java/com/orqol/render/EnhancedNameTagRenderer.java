package com.orqol.render;

import com.orqol.OrQol;
import com.orqol.api.OrqolRenderState;
import com.orqol.net.OrState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityAttachment;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 服务器通过 enhanced 通道下发的多行名牌。
 *
 * <p>OR+ 一直能收到这些行（第 0 行是带段位字形的玩家名，聊天时服务器会临时加一行
 * {@code ꢔ 内容}），但此前只把数据存在 {@link OrState} 里，没有渲染层，所以世界里只能看到
 * 原版单行名牌。这里按 Origin Enhanced 的渲染方式把整组行提交到实体名牌位置：
 * 每行间距 0.3105 格，整组再叠加服务器下发的垂直偏移。
 *
 * <p>为了不让“服务器不显示原版名牌”时连玩家名一起消失，第 0 行仍交给原版
 * {@code submitNameDisplay} 绘制（把 {@code nameTag} 换成服务器的第 0 行，并设置带偏移的挂点），
 * 第 1 行以后才由本类追加提交。这样即使追加提交出问题，玩家名至少还在。
 *
 * <p><b>头顶聊天必须保持服务端原文</b>：这里提交的 {@link Component} 全部直接来自
 * enhanced 名牌协议，不调用 {@code Lang} / Lingua Franca，也不套用聊天 AI 翻译。
 * 聊天栏的 {@code [译]} 追加行是独立通路，不能再接进头顶名牌。
 */
public final class EnhancedNameTagRenderer {
	/** 与 Origin Enhanced 一致的行距。 */
	private static final double LINE_SPACING = 0.3105;
	/** 原版 submitNameDisplay 在分数显示之后抬高名字的位移。 */
	private static final float SCORE_GAP = 9.0F * 1.15F * 0.025F;
	private static final AtomicBoolean FIRST_TAKEOVER_LOGGED = new AtomicBoolean();
	private static final AtomicBoolean FIRST_EXTRA_LOGGED = new AtomicBoolean();

	private EnhancedNameTagRenderer() {
	}

	/**
	 * extract 阶段：接管玩家名牌的第一行，并把剩余行挂到 render state。
	 *
	 * <p>不能要求原版 {@code renderState.nameTag != null}：OR 会让服务器接管名牌，
	 * 原版单行名牌本来就可能是空；官方 Origin Enhanced 也是直接取服务端下发的行来画。
	 */
	public static boolean extract(Entity entity, EntityRenderState renderState, float partialTick) {
		if (!(entity instanceof Player)) {
			return false;
		}
		// 和原版一致：第一人称相机实体不画自己的头顶名。
		if (entity == Minecraft.getInstance().getCameraEntity()) {
			return false;
		}
		if (Minecraft.getInstance().gui.hud.isHidden()) {
			return false;
		}
		// 服务端原文，按原样提交，不做翻译。
		List<Component> lines = OrState.nameLines(entity.getId());
		if (lines == null || lines.isEmpty()) {
			return false;
		}
		Component firstLine = lines.get(0);
		if (firstLine == null) {
			return false;
		}
		Vec3 base = entity.getAttachments()
			.getNullable(EntityAttachment.NAME_TAG, 0, entity.getYRot(partialTick));
		if (base == null) {
			return false;
		}
		double offset = OrState.nameOffset(entity.getId(), 0.0);
		Vec3 attachment = offset == 0.0 ? base : base.add(0.0, offset, 0.0);

		boolean vanillaMissing = renderState.nameTag == null;
		// 第 0 行走原版名牌渲染（这样服务端隐藏原版 nameTag 时玩家名也不会消失）。
		renderState.nameTag = firstLine;
		renderState.nameTagAttachment = attachment;

		OrqolRenderState orqolState = (OrqolRenderState) renderState;
		orqolState.orqol$setNameTagLines(lines);
		orqolState.orqol$setNameTagBase(attachment);
		if (FIRST_TAKEOVER_LOGGED.compareAndSet(false, true)) {
			OrQol.LOGGER.info("[ORQoL] 多行名牌渲染接管实体 {}：{} 行，原版名牌{}",
				entity.getId(), lines.size(), vanillaMissing ? "为空" : "存在");
		}
		return true;
	}

	/**
	 * submit 阶段尾部：原版已经画完第 0 行后，把第 1 行及以后按行距叠上去。
	 * 不取消原版方法，保证玩家名始终能走原版渲染链。
	 */
	public static void appendExtraLines(EntityRenderState renderState, PoseStack poseStack,
			SubmitNodeCollector submitNodeCollector, CameraRenderState camera, int offset) {
		OrqolRenderState orqolState = (OrqolRenderState) renderState;
		List<Component> lines = orqolState.orqol$getNameTagLines();
		if (lines == null || lines.size() <= 1) {
			return;
		}
		Vec3 base = orqolState.orqol$getNameTagBase();
		if (base == null) {
			return;
		}
		// 原版在有 scoreText 时会把 nameTag 再抬高 SCORE_GAP，追加的行要跟上同一行距。
		if (renderState.scoreText != null) {
			base = base.add(0.0, SCORE_GAP, 0.0);
		}
		if (FIRST_EXTRA_LOGGED.compareAndSet(false, true)) {
			OrQol.LOGGER.info("[ORQoL] 多行名牌追加渲染：{} 行", lines.size());
		}
		poseStack.pushPose();
		for (int i = 1; i < lines.size(); i++) {
			Component line = lines.get(i);
			if (line == null) {
				continue;
			}
			Vec3 lineAttachment = base.add(0.0, i * LINE_SPACING, 0.0);
			submitNodeCollector.submitNameTag(poseStack, lineAttachment, offset, line,
				!renderState.isDiscrete, renderState.lightCoords, camera);
			// line 是服务端名牌原文；不得在此处调用 Lang / LF / 聊天 AI 翻译。
		}
		poseStack.popPose();
	}
}
