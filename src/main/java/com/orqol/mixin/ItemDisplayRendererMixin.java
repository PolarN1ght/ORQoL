package com.orqol.mixin;

import com.orqol.render.gesture.GestureRenderHelper;
import com.orqol.render.CullingBoxes;
import com.orqol.render.PegasusTack;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.client.renderer.entity.state.ItemDisplayEntityRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.PlayerHeadBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Runs right after an item display's render state has been built: measures the tight culling box
 * and hands gesture body parts over to the gesture renderer.
 *
 * <p>（旧的「按坐标免染色」豁免已删除：光影下漆面采样修好之后，展示物的颜色直接用服务端值即可。）
 *
 * <p><b>5.9.7 性能</b>：这个接缝在主城每 5 秒被调用 60 万次。
 * <ul>
 *   <li>先用一次 {@link #orqol$isPlayerHead} 预筛：不是玩家头颅就完全不进两个手势函数
 *       （它们本来也会立刻返回 false，但每次都要取 itemRenderState + 两次 instanceof）；</li>
 *   <li>计时改用 {@link com.orqol.Prof.Hook} 槽位对象，热路径不再做字符串 map 查找。</li>
 * </ul>
 */
@Mixin(DisplayRenderer.ItemDisplayRenderer.class)
public abstract class ItemDisplayRendererMixin {

	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void orqol$afterExtract(Display.ItemDisplay entity, ItemDisplayEntityRenderState state,
			float partialTicks, CallbackInfo ci) {
		if (!com.orqol.config.OrqolConfig.get().displayOverride) {
			return;
		}
		if (com.orqol.render.IrisProbe.shadersInUse()) {
			com.orqol.render.FurnitureGlass.apply(entity, state.item);
		}
		PegasusTack.fit(entity, state, partialTicks);
		// 正常游玩（Prof 关闭）时只做一次开关判断，避开每个展示物 6 次计时方法调用；
		// /orqol prof 打开时仍保留完整分项计时。
			CullingBoxes.update(entity, state);
			if (orqol$isPlayerHead(entity)) {
				// 服务端动作系统：把「编码了身体部件编号的头颅显示实体」换成玩家模型部件。
				GestureRenderHelper.extractGestureRenderState(entity, state);
				// 命名雕像：光影下补回资源包着色器丢掉的位置补偿（阶段一，默认关闭）。
				GestureRenderHelper.fixStoneStatuePart(entity, state);
				// 上面两个 helper 会把“玩家头颅”换成完整的玩家模型部件 / 石像部件，
				// 实际渲染的肢体远大于 state.item 的头颅模型盒（而且石像/动作的原始
				// transformation 还带 ±8192 格的编码位移）。继续用模型盒做 A 的视锥剔除
				// 会把躯干/四肢错剔掉，实机表现为“人偶只剩头”。这类展示物不走模型盒剔除。
				if (entity instanceof com.orqol.api.OrqolCullBox holder) {
					holder.orqol$setCullingBox(null);
				}
			}
	}

	/** 两个手势函数共同的前置条件：这一格是不是带皮肤 profile 的玩家头颅。 */
	private static boolean orqol$isPlayerHead(Display.ItemDisplay entity) {
		Display.ItemDisplay.ItemRenderState itemState = entity.itemRenderState();
		if (itemState == null) {
			return false;
		}
		ItemStack stack = itemState.itemStack();
		if (!(stack.getItem() instanceof BlockItem blockItem)
				|| !(blockItem.getBlock() instanceof PlayerHeadBlock)) {
			return false;
		}
		return stack.get(DataComponents.PROFILE) != null;
	}

	/**
	 * 动作部件绘制：认出来以后就不画那个头颅物品，改用玩家皮肤的模型部件。
	 * （没认出来时 helper 返回 true，原逻辑照常执行。）
	 */
	@Inject(method = "submitInner", at = @At("HEAD"), cancellable = true)
	private void orqol$submitGesture(ItemDisplayEntityRenderState state, PoseStack poseStack,
			SubmitNodeCollector collector, int packedLight, float interpolation, CallbackInfo ci) {
		// 主城性能模式：item_display 不参与 Iris 阴影 pass（主画面照常渲染）。
		// 这里只跳过 submit，阴影 map 里就没有展示物；用户已确认可接受展示物少影子。
		if (com.orqol.config.OrqolConfig.get().skipDisplayShadows()
				&& com.orqol.render.finish.ExternalShaderPipeline.isShadowPass()) {
			ci.cancel();
			return;
		}
		if (!com.orqol.config.OrqolConfig.get().displayOverride) {
			return;
		}
			// 石像部件：光影下改用玩家模型部件画（位置已由 extract 阶段补偿）。
			if (!GestureRenderHelper.submitStoneStatuePart(state, poseStack, collector, packedLight)) {
				ci.cancel();
				return;
			}
			if (!GestureRenderHelper.submitGestureRenderState(state, poseStack, collector, packedLight)) {
				ci.cancel();
			}
	}
}
