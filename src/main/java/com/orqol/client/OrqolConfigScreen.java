package com.orqol.client;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import com.linguafranca.LinguaConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * OR+ 设置界面：逐项开关本模组自带功能，默认值就是当前代码里的默认值。
 *
 * <p>打开方式：{@code /orqol config}。所有开关即时生效并写回 config/orqol.json，
 * 其中「汉化总开关」在开启时会顺带强制启用内置中文资源包并重载。
 */
public final class OrqolConfigScreen extends Screen {
	private static final int PER_PAGE = 24;

	private record Toggle(String label, java.util.function.BooleanSupplier get, Runnable flip) {
	}

	private final List<Toggle> toggles;
	private int page;
	private final Screen parent;

	public OrqolConfigScreen() {
		this(null);
	}

	public OrqolConfigScreen(Screen parent) {
		super(Component.literal("OR+ 设置"));
		this.parent = parent;
		this.toggles = buildToggles();
	}

	private static List<Toggle> buildToggles() {
		List<Toggle> list = new ArrayList<>();
		OrqolConfig c = OrqolConfig.get();

		list.add(new Toggle("汉化总开关", () -> OrqolConfig.get().langEnabled, () -> {
			OrqolConfig cfg = OrqolConfig.get();
			cfg.langEnabled = !cfg.langEnabled;
			cfg.save();
			com.orqol.lingua.LinguaPort.applyEnabled(cfg.langEnabled);
			Lang.invalidateTranslationCaches();
			if (cfg.langEnabled) {
	
			}
		}));
		list.add(new Toggle("聊天 AI 翻译", () -> OrqolConfig.get().chatAiEnabled, () -> {
			OrqolConfig cfg = OrqolConfig.get();
			cfg.chatAiEnabled = !cfg.chatAiEnabled;
			cfg.save();
			com.orqol.lingua.LinguaPort.applyEnabled(cfg.chatAiEnabled);
			Lang.invalidateTranslationCaches();
		}));
		list.add(new Toggle("AI 兜底", () -> OrqolConfig.get().langAiFallback, () -> flip(cfg -> cfg.langAiFallback = !cfg.langAiFallback)));
		list.add(new Toggle("本地学习库", () -> OrqolConfig.get().langCache, () -> flip(cfg -> cfg.langCache = !cfg.langCache)));
		list.add(new Toggle("容器标题翻译", () -> OrqolConfig.get().containerTitleOverlay, () -> flip(cfg -> cfg.containerTitleOverlay = !cfg.containerTitleOverlay)));
		list.add(new Toggle("菜单说明翻译", () -> OrqolConfig.get().menuNoteOverlay, () -> flip(cfg -> cfg.menuNoteOverlay = !cfg.menuNoteOverlay)));
		list.add(new Toggle("世界悬浮面板", () -> OrqolConfig.get().worldTooltipOverlay, () -> flip(cfg -> cfg.worldTooltipOverlay = !cfg.worldTooltipOverlay)));
		list.add(new Toggle("Boss 血条翻译", () -> OrqolConfig.get().bossBarOverlay, () -> flip(cfg -> cfg.bossBarOverlay = !cfg.bossBarOverlay)));
		list.add(new Toggle("进度提示翻译", () -> OrqolConfig.get().toastOverlay, () -> flip(cfg -> cfg.toastOverlay = !cfg.toastOverlay)));
		list.add(new Toggle("木牌翻译", () -> OrqolConfig.get().signTranslate, () -> flip(cfg -> cfg.signTranslate = !cfg.signTranslate)));
		list.add(new Toggle("HUD 横幅翻译", () -> OrqolConfig.get().hudBannerTranslate, () -> flip(cfg -> cfg.hudBannerTranslate = !cfg.hudBannerTranslate)));
		list.add(new Toggle("大字形支持", () -> OrqolConfig.get().largeGlyphs, () -> flip(cfg -> cfg.largeGlyphs = !cfg.largeGlyphs)));
		list.add(new Toggle("玩家名保护", () -> OrqolConfig.get().nameProtection, () -> flip(cfg -> cfg.nameProtection = !cfg.nameProtection)));

		list.add(new Toggle("火箭 HUD", () -> OrqolConfig.get().rocketHudEnabled, () -> flip(cfg -> cfg.rocketHudEnabled = !cfg.rocketHudEnabled)));
		list.add(new Toggle("火箭 HUD 预览", () -> OrqolConfig.get().rocketHudPreview, () -> flip(cfg -> cfg.rocketHudPreview = !cfg.rocketHudPreview)));
		list.add(new Toggle("提交清单 HUD", () -> OrqolConfig.get().streakHudEnabled, () -> {
			flip(cfg -> cfg.streakHudEnabled = !cfg.streakHudEnabled);
			if (OrqolConfig.get().streakHudEnabled) {
				// 与 Z 键开关同一行为：打开时主动静默拉一次清单（不弹界面）。
				com.orqol.client.StreakTasks.requestIfStale();
			}
		}));
		list.add(new Toggle("提交清单自动请求", () -> OrqolConfig.get().streakAutoRequest, () -> flip(cfg -> cfg.streakAutoRequest = !cfg.streakAutoRequest)));
		list.add(new Toggle("命令宏", () -> OrqolConfig.get().commandMacrosEnabled, () -> flip(cfg -> cfg.commandMacrosEnabled = !cfg.commandMacrosEnabled)));
		list.add(new Toggle("命令补全", () -> OrqolConfig.get().autoCompletion, () -> flip(cfg -> cfg.autoCompletion = !cfg.autoCompletion)));
		list.add(new Toggle("剔除优化", () -> OrqolConfig.get().cullingOptimization, () -> flip(cfg -> cfg.cullingOptimization = !cfg.cullingOptimization)));
		list.add(new Toggle("皮肤缓存修复", () -> OrqolConfig.get().skinCacheRepair, () -> flip(cfg -> cfg.skinCacheRepair = !cfg.skinCacheRepair)));
		list.add(new Toggle("强制无边框全屏", () -> OrqolConfig.get().forceBorderlessFullscreen, () -> flip(cfg -> cfg.forceBorderlessFullscreen = !cfg.forceBorderlessFullscreen)));
		list.add(new Toggle("可疑方块保护", () -> OrqolConfig.get().protectSuspiciousBlocks, () -> flip(cfg -> cfg.protectSuspiciousBlocks = !cfg.protectSuspiciousBlocks)));
		list.add(new Toggle("拍卖成交提示音", () -> OrqolConfig.get().auctionPing, () -> flip(cfg -> cfg.auctionPing = !cfg.auctionPing)));
		list.add(new Toggle("快速上架窗口", () -> OrqolConfig.get().auctionQuickList, () -> flip(cfg -> cfg.auctionQuickList = !cfg.auctionQuickList)));
		list.add(new Toggle("炫彩兼容", () -> OrqolConfig.get().finishCompatibility, () -> flip(cfg -> cfg.finishCompatibility = !cfg.finishCompatibility)));
		list.add(new Toggle("雕像着色器修复", () -> OrqolConfig.get().statueShaderFix, () -> flip(cfg -> cfg.statueShaderFix = !cfg.statueShaderFix)));
		list.add(new Toggle("社交菜单过滤", () -> OrqolConfig.get().socialMenuFilter, () -> flip(cfg -> cfg.socialMenuFilter = !cfg.socialMenuFilter)));
		list.add(new Toggle("过场动画增强", () -> OrqolConfig.get().cutsceneEnhancements, () -> flip(cfg -> cfg.cutsceneEnhancements = !cfg.cutsceneEnhancements)));
		list.add(new Toggle("自定义物品 ID", () -> OrqolConfig.get().customItemIds, () -> flip(cfg -> cfg.customItemIds = !cfg.customItemIds)));
		list.add(new Toggle("自定义方块物品", () -> OrqolConfig.get().customBlockItemPass, () -> flip(cfg -> cfg.customBlockItemPass = !cfg.customBlockItemPass)));
		list.add(new Toggle("自定义方块平滑破坏", () -> OrqolConfig.get().customBlockBreakSmooth, () -> flip(cfg -> cfg.customBlockBreakSmooth = !cfg.customBlockBreakSmooth)));
		list.add(new Toggle("UI 调试日志", () -> OrqolConfig.get().uiProbe, () -> flip(cfg -> cfg.uiProbe = !cfg.uiProbe)));
		list.add(new Toggle("交互请求提醒", () -> OrqolConfig.get().interactionAlerts, () -> flip(cfg -> cfg.interactionAlerts = !cfg.interactionAlerts)));
		list.add(new Toggle("聊天频道固定", () -> OrqolConfig.get().chatChannelsEnabled, () -> flip(cfg -> cfg.chatChannelsEnabled = !cfg.chatChannelsEnabled)));
		list.add(new Toggle("邀请确认弹窗", () -> OrqolConfig.get().requestPopupEnabled, () -> flip(cfg -> cfg.requestPopupEnabled = !cfg.requestPopupEnabled)));
		return list;
	}

	private static void flip(java.util.function.Consumer<OrqolConfig> action) {
		OrqolConfig cfg = OrqolConfig.get();
		action.accept(cfg);
		cfg.save();
		Lang.invalidateTranslationCaches();
	}

	@Override
	protected void init() {
		int perColumn = 8;
		int columns = 3;
		int buttonWidth = 150;
		int buttonHeight = 20;
		int gap = 4;
		int totalWidth = columns * buttonWidth + (columns - 1) * gap;
		int left = (this.width - totalWidth) / 2;
		int top = 40;

		int start = page * PER_PAGE;
		int end = Math.min(start + columns * perColumn, toggles.size());
		for (int i = start; i < end; i++) {
			Toggle toggle = toggles.get(i);
			int index = i - start;
			int column = index / perColumn;
			int row = index % perColumn;
			int x = left + column * (buttonWidth + gap);
			int y = top + row * (buttonHeight + gap);
			addRenderableWidget(Button.builder(label(toggle), button -> {
				toggle.flip().run();
				rebuildWidgets();
			}).bounds(x, y, buttonWidth, buttonHeight).build());
		}

		int bottom = this.height - 32;
		if (page > 0) {
			addRenderableWidget(Button.builder(Component.literal("上一页"), b -> {
				page--;
				rebuildWidgets();
			}).bounds(left, bottom, 70, 20).build());
		}
		if ((page + 1) * PER_PAGE < toggles.size()) {
			addRenderableWidget(Button.builder(Component.literal("下一页"), b -> {
				page++;
				rebuildWidgets();
			}).bounds(left + totalWidth - 70, bottom, 70, 20).build());
		}
		addRenderableWidget(Button.builder(Component.literal("完成"), b -> onClose())
			.bounds(left + totalWidth / 2 - 50, bottom, 100, 20).build());
		// 聊天 AI 翻译的接口设置（端点 / 模型 / API Key）
		addRenderableWidget(Button.builder(Component.literal("AI 接口设置"), b -> {
			Minecraft client = Minecraft.getInstance();
			if (client != null && client.gui != null) {
				client.gui.setScreen(new ChatAiScreen(this));
			}
		}).bounds(left, bottom - 24, 110, 20).build());
	}

	private static Component label(Toggle toggle) {
		boolean on = toggle.get().getAsBoolean();
		return Component.literal(toggle.label() + "：" + (on ? "开" : "关"));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(this.font, this.title, this.width / 2, 16, 0xFFFFFFFF);
		String tip = "默认值即当前版本出厂状态；改动会立即保存到 config/orqol.json";
		graphics.text(this.font, tip, this.width / 2 - this.font.width(tip) / 2, this.height - 46, 0xFFA0A0A0);
	}

	@Override
	public void onClose() {
		Minecraft client = Minecraft.getInstance();
		if (client != null && client.gui != null) {
			client.gui.setScreen(parent);
		}
	}
}
