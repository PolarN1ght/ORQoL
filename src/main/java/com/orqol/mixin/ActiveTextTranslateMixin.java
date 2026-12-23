package com.orqol.mixin;

import com.linguafranca.Channel;
import com.linguafranca.TextTranslator;
import com.orqol.lang.Lang;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.TextAlignment;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 26.3 新增的文本采集管线（{@link ActiveTextCollector}）：服务端 UI 的说明框、折扣行等
 * 直接以 {@code accept(alignment, x, y, params, component)} 提交，不经过 GuiGraphicsExtractor
 * 的绘制方法，所以之前的钩子都盖不到。这里在提交点把组件换掉，颜色等样式沿用原组件。
 *
 * <p>这是界面汉化**唯一**在生效的通道（{@code GuiTextTranslateMixin} 因描述符问题从未生效，
 * 1.7.5 起不再注册，界面行为以这条为准）。改动此文件等于改界面表现，先确认再动。
 */
@Mixin(ActiveTextCollector.class)
public interface ActiveTextTranslateMixin {

	/**
	 * 26.3 的 StringWidget / MultiLineLabel（Dialog 标题、正文和自绘面板标签）走
	 * ActiveTextCollector 的序列重载，不走上面的 Component 重载。这里补上序列路径，
	 * 让可点击文本也能经 LF 翻译；样式/ClickEvent 按原序列保留。
	 */
	@Inject(method = "accept(IILnet/minecraft/util/FormattedCharSequence;)V",
		at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$translateCollectedSeq(int x, int y, FormattedCharSequence text, CallbackInfo ci) {
		if (!Lang.translationOn() || text == null) {
			return;
		}
		FormattedCharSequence translated = Lang.translateSequence(text);
		if (translated != null && translated != text) {
			((ActiveTextCollector) this).accept(TextAlignment.LEFT, x, y,
				((ActiveTextCollector) this).defaultParameters(), translated);
			ci.cancel();
		}
	}

	@Inject(method = "accept(Lnet/minecraft/client/gui/TextAlignment;IILnet/minecraft/util/FormattedCharSequence;)V",
		at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$translateCollectedSeq(TextAlignment alignment, int x, int y,
			FormattedCharSequence text, CallbackInfo ci) {
		if (!Lang.translationOn() || text == null) {
			return;
		}
		FormattedCharSequence translated = Lang.translateSequence(text);
		if (translated != null && translated != text) {
			((ActiveTextCollector) this).accept(alignment, x, y,
				((ActiveTextCollector) this).defaultParameters(), translated);
			ci.cancel();
		}
	}

	@Inject(method = "accept(IILnet/minecraft/network/chat/Component;)V",
		at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$translateCollectedComponent(int x, int y, Component text, CallbackInfo ci) {
		if (!Lang.translationOn() || text == null) {
			return;
		}
		FormattedCharSequence translated = Lang.translateSequence(text.getVisualOrderText());
		if (translated != null) {
			((ActiveTextCollector) this).accept(TextAlignment.LEFT, x, y,
				((ActiveTextCollector) this).defaultParameters(), translated);
			ci.cancel();
		}
	}

	@Inject(method = "accept(Lnet/minecraft/client/gui/TextAlignment;IILnet/minecraft/client/gui/ActiveTextCollector$Parameters;Lnet/minecraft/network/chat/Component;)V",
		at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$translateCollected(TextAlignment alignment, int x, int y,
			ActiveTextCollector.Parameters params, Component text, CallbackInfo ci) {
		// 总开关关掉时这条通道也必须放行原文，否则界面会残留中文。
		if (!Lang.translationOn()) {
			return;
		}
		// LF 没有「ActiveText 整段翻译」这条通道（它只拦 DialogScreen 的 FCS 重载做覆盖层）。
		// 这里以前用组件重建翻译，会把服务端下发的叶子颜色（灰）压成 root 的白色——
		// 用户实测 Navigator 说明色不对就是这条造成的。按 LF 只保留探针，不做翻译。	}
		// 记忆版：同一个 Component 每帧只真正翻译一次；没翻译时直接返回原组件（== 短路）。
		Component translated = TextTranslator.withChannel(Channel.UI,
			() -> Lang.translateHologramCached(text));
		if (translated == null || translated == text) {
			return;
		}
		// 视觉守卫：译文比原文宽太多（或原文宽度已知而中文超出）就保留英文——
		// 服务端按原文字宽排版，译文一长就会顶出说明框（用户实测「视觉差距大」）。
		net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
		if (client != null && client.font != null) {
			int originalWidth = client.font.width(text);
			int translatedWidth = client.font.width(translated);
			if (originalWidth > 0 && translatedWidth > originalWidth + 12) {
				return;
			}
		}
		((ActiveTextCollector) this).accept(alignment, x, y, params, translated);
		ci.cancel();
	}
}
