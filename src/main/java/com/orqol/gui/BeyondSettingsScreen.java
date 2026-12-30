package com.orqol.gui;

import com.orqol.OrQol;
import com.orqol.client.ChatAiScreen;
import com.orqol.client.OrqolConfigScreen;
import com.orqol.config.OrqolConfig;
import com.orqol.gui.BeyondSettingsLayout.Box;
import com.orqol.gui.BeyondSettingsLayout.Field;
import com.orqol.lang.Lang;
import com.orqol.lingua.LinguaPort;
import net.minecraft.client.GraphicsPreset;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.LanguageSelectScreen;
import net.minecraft.client.gui.screens.options.SkinCustomizationScreen;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.gui.screens.packs.PackSelectionScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.ChatVisiblity;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleFunction;

/** 分类设置页。保留键位、滑块、分页与服务器地址等原有设置逻辑。 */
public final class BeyondSettingsScreen extends RealmsScreen {
	private static final String TEXTURE_ROOT = "textures/gui/realms/options/";

	private static final Texture BACK = new Texture(OrQol.id(TEXTURE_ROOT + "option_back.png"), 88, 19);
	private static final Texture BACK_ACTIVE =
		new Texture(OrQol.id(TEXTURE_ROOT + "option_back_active.png"), 88, 19);
	private static final Texture CHECK_ACTIVE =
		new Texture(OrQol.id(TEXTURE_ROOT + "checkmark_active.png"), 33, 16);
	private static final Texture CHECK_NORMAL =
		new Texture(OrQol.id(TEXTURE_ROOT + "checkmark.png"), 33, 16);
	private static final Texture CHECK_HOVER =
		new Texture(OrQol.id(TEXTURE_ROOT + "checkmark_hover.png"), 33, 16);

	private static final Texture ORB_SWITCH_ON =
		new Texture(OrQol.id(TEXTURE_ROOT + "orb_switch_on.png"), 33, 16);
	private static final Texture ORB_SWITCH_OFF =
		new Texture(OrQol.id(TEXTURE_ROOT + "orb_switch_off.png"), 33, 16);

	private static final Texture ORB_PAGE_PREV =
		new Texture(OrQol.id(TEXTURE_ROOT + "orb_page_prev.png"), 16, 16);
	private static final Texture ORB_PAGE_NEXT =
		new Texture(OrQol.id(TEXTURE_ROOT + "orb_page_next.png"), 16, 16);
	private static final Texture ORB_PAGE_PREV_DIM =
		new Texture(OrQol.id(TEXTURE_ROOT + "orb_page_prev_dim.png"), 16, 16);
	private static final Texture ORB_PAGE_NEXT_DIM =
		new Texture(OrQol.id(TEXTURE_ROOT + "orb_page_next_dim.png"), 16, 16);

	private static final Identifier SLIDER_SPRITE = Identifier.parse("widget/slider");
	private static final Identifier SLIDER_HIGHLIGHTED_SPRITE = Identifier.parse("widget/slider_highlighted");
	private static final Identifier SLIDER_HANDLE_SPRITE = Identifier.parse("widget/slider_handle");
	private static final Identifier SLIDER_HANDLE_HIGHLIGHTED_SPRITE =
		Identifier.parse("widget/slider_handle_highlighted");

	private final Screen parent;
	private BeyondSettingsLayout.Layout layout;
	private BeyondSettingsVideoLayout.Layout videoLayout;
	private BeyondSettingsAudioLayout.Layout audioLayout;
	private BeyondSettingsAccessibilityLayout.Layout accessibilityLayout;
	private BeyondSettingsControlsLayout.Layout controlsLayout;
	private BeyondSettingsOrbLayout.Layout orbLayout;
	private EditBox orbServerIpInput;
	private EditBox orbApiKeyInput;
	private int orbConfigPage;
	private int orbConfigPages = 1;
	private boolean pauseShadeChanged;
	private boolean effectsOpen;
	private BeyondSettingsLayout.Tab currentTab;

	public BeyondSettingsScreen(Screen parent) {
		this(parent, BeyondSettingsLayout.Tab.CHAT);
	}

	BeyondSettingsScreen(Screen parent, BeyondSettingsLayout.Tab tab) {
		super(Component.literal("设置"));
		this.currentTab = tab;
		this.parent = parent;
	}

	@Override
	protected void init() {
		boolean english = MenuText.english();
		this.layout = BeyondSettingsLayout.compute(this.width, this.height, english);
		this.videoLayout = BeyondSettingsVideoLayout.compute(this.width, this.height, english);
		this.audioLayout = BeyondSettingsAudioLayout.compute(this.width, this.height, english);
		this.accessibilityLayout = BeyondSettingsAccessibilityLayout.compute(this.width, this.height, english);
		this.controlsLayout = BeyondSettingsControlsLayout.compute(this.width, this.height, english);
		this.orbLayout = BeyondSettingsOrbLayout.compute(this.width, this.height, english);
		this.orbServerIpInput = null;
		this.orbApiKeyInput = null;

		for (BeyondSettingsLayout.TabBox tab : this.layout.tabs()) {
			ImageButton button = new ImageButton(tab.box(),
				tabTexture(tab.tab(), tab.tab() == this.currentTab), tabTexture(tab.tab(), true),
				() -> selectTab(tab.tab()), tab.tab().narration());
			if (tab.tab() == BeyondSettingsLayout.Tab.MODS) {
				button.setTooltip(Tooltip.create(Component.literal(MenuText.tr("打开模组菜单（需要安装 ModMenu）"))));
			}
			addRenderableWidget(button);
		}

		addRenderableWidget(new ImageButton(this.layout.back(), BACK, BACK_ACTIVE,
			this::goBack, "返回"));

		switch (this.currentTab) {
			case VIDEO -> {
				if (effectsOpen) addEffectsPage();
				else addVideoPage();
			}
			case MUSIC -> addAudioPage();
			case CONTROLS -> addControlsPage();
			case ACCESSIBILITY -> addAccessibilityPage();
			case ORB -> addOrbPage();
			default -> addChatPage();
		}
	}

	private static boolean isNativeTab(BeyondSettingsLayout.Tab tab) {
		return tab == BeyondSettingsLayout.Tab.CHAT || tab == BeyondSettingsLayout.Tab.VIDEO
			|| tab == BeyondSettingsLayout.Tab.MUSIC || tab == BeyondSettingsLayout.Tab.CONTROLS
			|| tab == BeyondSettingsLayout.Tab.ACCESSIBILITY || tab == BeyondSettingsLayout.Tab.ORB;
	}

	/** 双语标题和图案已合在同一张贴图，名称只用于旁白。 */
	private AbstractWidget addCard(Box box,
			String sprite, String name, Runnable action) {
		var bounds = new RealmsCanvas.Box(box.x(), box.y(), box.width(), box.height());
		return addRenderableWidget(RealmsUi.button(bounds, "details/" + sprite, name, action, null));
	}

	private void addChatPage() {
		addCard(this.layout.changeLanguage(), "language", "更改语言", this::openLanguage);

		var options = this.minecraft.options;
		OptionToggle visibility = new OptionToggle(this.layout.chatVisibility(),
			() -> options.chatVisibility().get() == ChatVisiblity.FULL,
			() -> options.chatVisibility().set(
				options.chatVisibility().get() == ChatVisiblity.FULL ? ChatVisiblity.HIDDEN : ChatVisiblity.FULL),
			"聊天可见性");
		addRenderableWidget(visibility);
		addBooleanToggle(this.layout.chatColors(), options.chatColors(), "聊天颜色");
		addBooleanToggle(this.layout.webLinks(), options.chatLinks(), "网页链接");
		addBooleanToggle(this.layout.promptOnLinks(), options.chatLinksPrompt(), "链接提示");
		addBooleanToggle(this.layout.commandList(), options.autoSuggestions(), "命令提示");
		addBooleanToggle(this.layout.reducedF3(), options.reducedDebugInfo(), "简化调试信息");

		addSlider(this.layout.chatOpacity(), 0.1D, 1.0D,
			() -> options.chatOpacity().get(), value -> options.chatOpacity().set(value), "聊天文字不透明度",
			BeyondSettingsScreen::percentage);
		addSlider(this.layout.bgOpacity(), 0.0D, 1.0D,
			() -> options.textBackgroundOpacity().get(), value -> options.textBackgroundOpacity().set(value),
			"背景不透明度",
			BeyondSettingsScreen::percentage);
		addSlider(this.layout.chatSize(), 0.0D, 1.0D,
			() -> options.chatScale().get(), value -> options.chatScale().set(value), "聊天文字大小",
			BeyondSettingsScreen::percentage);
		addSlider(this.layout.lineSpacing(), 0.0D, 1.0D,
			() -> options.chatLineSpacing().get(), value -> options.chatLineSpacing().set(value), "行间距",
			BeyondSettingsScreen::percentage);
		addSlider(this.layout.chatDelay(), 0.0D, 1.0D,
			() -> options.chatDelay().get(), value -> options.chatDelay().set(value), "聊天延迟",
			v -> MenuText.english()
				? (v == 0 ? MenuText.tr("聊天延迟关闭") : MenuText.tr("聊天延迟秒数").formatted(String.format(java.util.Locale.ROOT, "%.1f", v)))
				: round2(v) + " 秒");
		addSlider(this.layout.chatWidth(), 0.0D, 1.0D,
			() -> options.chatWidth().get(), value -> options.chatWidth().set(value), "聊天宽度",
			v -> Math.round(40 + v * 280) + " 像素");
		addSlider(this.layout.focusedHeight(), 0.0D, 1.0D,
			() -> options.chatHeightFocused().get(), value -> options.chatHeightFocused().set(value),
			"聚焦高度",
			v -> Math.round(20 + v * 160) + " 像素");
		addSlider(this.layout.unfocusedHeight(), 0.0D, 1.0D,
			() -> options.chatHeightUnfocused().get(), value -> options.chatHeightUnfocused().set(value),
			"未聚焦高度",
			v -> Math.round(20 + v * 160) + " 像素");
	}

	private void showEffects(boolean open) {
		effectsOpen = open;
		minecraft.execute(() -> {
			if (minecraft.gui.screen() == this) rebuildWidgets();
		});
	}

	private void openEffect(VideoEffect effect) {
		minecraft.options.save();
		VideoEffects.open(effect, this, this::openMoreVideoOptions);
	}

	private void addEffectsPage() {
		boolean en = MenuText.english();
		int index = 0;
		for (VideoEffect effect : VideoEffects.installed()) {
			var row = BeyondSettingsVideoLayout.effectRow(width, height, index++, effect.hasSwitch(), en);
			String name = effect.label(en);
			String settings = effect == VideoEffect.ANIMATED
				? MenuText.pick("在视频设置中管理动态纹理", "Manage animated textures in Video Settings")
				: MenuText.pick("打开原模组设置", "Open mod settings");
			addCard(row.card(), effect.sprite(), name, () -> openEffect(effect))
				.setTooltip(Tooltip.create(Component.literal(name + " · " + settings)));
			if (!effect.hasSwitch()) continue;
			Boolean on = VideoEffects.read(effect);
			Texture texture = Boolean.TRUE.equals(on) ? ORB_SWITCH_ON : ORB_SWITCH_OFF;
			String hint = on == null ? MenuText.pick("快捷开关不可用，请点击左侧插画", "Use the settings card on the left")
				: MenuText.pick(on ? "关闭" : "开启", on ? "Disable " : "Enable ") + name;
			ImageButton toggle = new ImageButton(row.toggle(), texture, texture, () -> {
				VideoEffects.set(effect, !Boolean.TRUE.equals(on));
				showEffects(true);
			}, hint);
			toggle.active = on != null;
			String note = VideoEffects.hint(effect);
			toggle.setTooltip(Tooltip.create(Component.literal(on == null || note.equals(name) ? hint : hint + "\n" + note)));
			addRenderableWidget(toggle);
		}
	}

	private void addVideoPage() {
		List<VideoEffect> effects = VideoEffects.installed();
		if (effects.contains(VideoEffect.SHADERS)) {
			addCard(BeyondSettingsVideoLayout.shortcut(width, height, true, MenuText.english()), "shaders", "光影设置",
				() -> openEffect(VideoEffect.SHADERS));
		}
		if (!effects.isEmpty()) {
			addCard(BeyondSettingsVideoLayout.shortcut(width, height, false, MenuText.english()), "effects", "模组特效",
				() -> showEffects(true));
		}
		var options = this.minecraft.options;
		BeyondSettingsVideoLayout.Layout page = this.videoLayout;
		addCard(page.resourcePacks(), "packs", "资源包", this::openResourcePacks);
		addCard(page.skinCustomization(), "skin", "皮肤自定义", this::openSkinCustomization);
		addCard(page.moreVideoOptions(), "video_more", "更多视频选项", this::openMoreVideoOptions);

		addCard(page.fast(), "fast", "流畅", () -> options.graphicsPreset().set(GraphicsPreset.FAST));
		addCard(page.fancy(), "fancy", "精致", () -> options.graphicsPreset().set(GraphicsPreset.FANCY));
		addCard(page.fabulous(), "fabulous", "极佳", () -> options.graphicsPreset().set(GraphicsPreset.FABULOUS));

		addSlider(page.renderDistance(), 2.0D, 64.0D,
			() -> options.renderDistance().get().doubleValue(),
			value -> options.renderDistance().set((int) Math.round(value)), "渲染距离",
			v -> BeyondSettingsVideoLayout.renderDistanceText((int) v));
		addSlider(page.simulationDistance(), 5.0D, 32.0D,
			() -> options.simulationDistance().get().doubleValue(),
			value -> options.simulationDistance().set((int) Math.round(value)), "模拟距离",
			v -> BeyondSettingsVideoLayout.simulationDistanceText((int) v));
		addSlider(page.fov(), -1.0D, 1.0D,
			() -> BeyondSettingsVideoLayout.fovSliderValue(options.fov().get()),
			value -> options.fov().set(BeyondSettingsVideoLayout.fovDegreesFromSlider(value)), "视场角",
			v -> BeyondSettingsVideoLayout.fovText(BeyondSettingsVideoLayout.fovDegreesFromSlider(v)));
		addSlider(page.maxFramerate(), 10.0D, 260.0D,
			() -> options.framerateLimit().get().doubleValue(),
			value -> options.framerateLimit().set((int) Math.round(value)), "最大帧率",
			v -> BeyondSettingsVideoLayout.maxFramerateText((int) v));
		addSlider(page.pauseShade(), 0.0D, BeyondPauseLayout.MAX_SHADE,
			() -> Math.clamp(OrqolConfig.get().beyondPauseShade, 0, BeyondPauseLayout.MAX_SHADE),
			value -> {
				int level = (int) Math.round(value);
				OrqolConfig config = OrqolConfig.get();
				if (config.beyondPauseShade != level) {
					config.beyondPauseShade = level;
					this.pauseShadeChanged = true;
				}
			}, "暂停遮罩强度", v -> BeyondSettingsVideoLayout.pauseShadeText((int) v));

		addBooleanToggle(page.vsync(), options.enableVsync(), "垂直同步");
		addBooleanToggle(page.seeThroughLeaves(), options.cutoutLeaves(), "可透视树叶");
		addBooleanToggle(page.smoothLighting(), options.ambientOcclusion(), "平滑光照");
		addBooleanToggle(page.entityShadows(), options.entityShadows(), "实体阴影");
		addBooleanToggle(page.improvedTransparency(), options.improvedTransparency(), "改进透明显示");
	}

	private void addControlsPage() {
		BeyondSettingsControlsLayout.Layout page = this.controlsLayout;
		var options = this.minecraft.options;
		addCard(page.keyBinds(), "bindings", "按键绑定", this::openKeyBindsScreen);

		addSlider(page.mouseSensitivity(), 0.0D, 1.0D,
			() -> options.sensitivity().get(),
			value -> options.sensitivity().set(value), "鼠标灵敏度",
			v -> {
				if (MenuText.english() && v == 0) return MenuText.tr("最低灵敏度");
				if (MenuText.english() && v == 1) return MenuText.tr("最高灵敏度");
				return BeyondSettingsControlsLayout.mouseSensitivityText(v);
			});
		addSlider(page.scrollSensitivity(), 0.01D, 10.0D,
			() -> options.mouseWheelSensitivity().get(),
			value -> options.mouseWheelSensitivity().set(value), "滚轮灵敏度",
			BeyondSettingsControlsLayout::scrollSensitivityText);
		addSlider(page.sprintWindow(), 0.0D, 10.0D,
			() -> options.sprintWindow().get().doubleValue(),
			value -> options.sprintWindow().set((int) Math.round(value)), "疾跑窗口",
			v -> BeyondSettingsControlsLayout.sprintWindowText((int) v));

		addBooleanToggle(page.discreteScrolling(), options.discreteMouseScroll(), "离散滚动");
		addBooleanToggle(page.invertMouseX(), options.invertMouseX(), "反转鼠标 X");
		addBooleanToggle(page.invertMouseY(), options.invertMouseY(), "反转鼠标 Y");
		addBooleanToggle(page.cursorChanges(), options.allowCursorChanges(), "光标变化");
		addBooleanToggle(page.sneakMode(), options.toggleCrouch(), "潜行模式");
		addBooleanToggle(page.attackMode(), options.toggleAttack(), "攻击模式");
		addBooleanToggle(page.sprintMode(), options.toggleSprint(), "疾跑模式");
		addBooleanToggle(page.useMode(), options.toggleUse(), "使用物品模式");
		addBooleanToggle(page.autoJump(), options.autoJump(), "自动跳跃");
	}

	private void addAudioPage() {
		BeyondSettingsAudioLayout.Layout page = this.audioLayout;
		addCard(page.moreSoundOptions(), "audio_more", "更多声音选项", this::openMoreSoundOptions);

		addBooleanToggle(page.subtitles(), this.minecraft.options.showSubtitles(), "字幕");
		addBooleanToggle(page.directionalAudio(), this.minecraft.options.directionalAudio(),
			"定向音频");

		addSoundSlider(page.master(), SoundSource.MASTER, "主音量");
		addSoundSlider(page.music(), SoundSource.MUSIC, "音乐");
		addSoundSlider(page.noteBlocks(), SoundSource.RECORDS, "音符盒");
		addSoundSlider(page.weather(), SoundSource.WEATHER, "天气");
		addSoundSlider(page.blocks(), SoundSource.BLOCKS, "方块");
		addSoundSlider(page.hostile(), SoundSource.HOSTILE, "敌对生物");
		addSoundSlider(page.friendly(), SoundSource.NEUTRAL, "友好生物");
		addSoundSlider(page.players(), SoundSource.PLAYERS, "玩家");
		addSoundSlider(page.ambient(), SoundSource.AMBIENT, "环境");
		addSoundSlider(page.narrator(), SoundSource.VOICE, "旁白");
		addSoundSlider(page.ui(), SoundSource.UI, "界面");
	}

	private void addAccessibilityPage() {
		BeyondSettingsAccessibilityLayout.Layout page = this.accessibilityLayout;
		var options = this.minecraft.options;

		addBooleanToggle(page.viewBobbing(), options.bobView(), "视角摇晃");
		addBooleanToggle(page.skyFlashes(), options.hideLightningFlash(), "天空闪光");

		addOptionSlider(page.distortionEffects(), options.screenEffectScale(), "扭曲效果");
		addOptionSlider(page.fovEffects(), options.fovEffectScale(), "视场角效果");
		addOptionSlider(page.darknessPulsing(), options.darknessEffectScale(), "黑暗脉动");
		addOptionSlider(page.damageTilt(), options.damageTiltStrength(), "受伤倾斜");
		addOptionSlider(page.glintStrength(), options.glintStrength(), "附魔光效强度");
		addOptionSlider(page.glintSpeed(), options.glintSpeed(), "附魔光效速度");
	}

	private void addSoundSlider(Field field, SoundSource source, String narration) {
		var option = this.minecraft.options.getSoundSourceOptionInstance(source);
		addSlider(field, 0.0D, 1.0D, option::get, option::set, narration, BeyondSettingsAudioLayout::volumeText);
	}

	private void addOptionSlider(Field field,
			net.minecraft.client.OptionInstance<Double> option, String narration) {
		addSlider(field, 0.0D, 1.0D, option::get, option::set, narration, BeyondSettingsAccessibilityLayout::percentageText);
	}

	private void addBooleanToggle(Field field,
			net.minecraft.client.OptionInstance<Boolean> option, String narration) {
		addRenderableWidget(new OptionToggle(field, option::get, () -> option.set(!option.get()), narration));
	}

	private void addOrbPage() {
		BeyondSettingsOrbLayout.Layout page = this.orbLayout;
		addCard(page.translation(), "translation", "翻译接口", () -> openScreen(new ChatAiScreen(this)))
			.setTooltip(Tooltip.create(Component.literal(MenuText.tr("选择翻译服务商，填写密钥并测试"))));
		List<OrqolConfigScreen.Toggle> toggles = OrqolConfigScreen.toggleCatalog();
		int total = toggles.size();
		this.orbConfigPages = Math.max(1,
			(total + BeyondSettingsOrbLayout.PAGE_SIZE - 1) / BeyondSettingsOrbLayout.PAGE_SIZE);
		if (this.orbConfigPage < 0) {
			this.orbConfigPage = 0;
		}
		if (this.orbConfigPage >= this.orbConfigPages) {
			this.orbConfigPage = this.orbConfigPages - 1;
		}
		int start = this.orbConfigPage * BeyondSettingsOrbLayout.PAGE_SIZE;
		int end = Math.min(start + BeyondSettingsOrbLayout.PAGE_SIZE, total);
		for (int index = start; index < end; index++) {
			Box box = page.itemBox(index - start);
			OrqolConfigScreen.Toggle toggle = toggles.get(index);
			OrbToggleRow row = new OrbToggleRow(box, toggle, this.layout.scale(), () -> {
				toggle.flip().run();
				this.rebuildWidgets();
			});
			row.setTooltip(Tooltip.create(toggle.tooltip()));
			addRenderableWidget(row);
		}
		if (this.orbConfigPages > 1) {
			OrbPageArrow previous = new OrbPageArrow(page.prevPage(), ORB_PAGE_PREV,
				ORB_PAGE_PREV_DIM, () -> {
					if (this.orbConfigPage > 0) {
						this.orbConfigPage--;
						this.rebuildWidgets();
					}
				}, "上一页");
			previous.active = this.orbConfigPage > 0;
			previous.setTooltip(Tooltip.create(Component.literal(MenuText.tr("上一页"))));
			addRenderableWidget(previous);

			OrbPageArrow next = new OrbPageArrow(page.nextPage(), ORB_PAGE_NEXT,
				ORB_PAGE_NEXT_DIM, () -> {
					if (this.orbConfigPage + 1 < this.orbConfigPages) {
						this.orbConfigPage++;
						this.rebuildWidgets();
					}
				}, "下一页");
			next.active = this.orbConfigPage + 1 < this.orbConfigPages;
			next.setTooltip(Tooltip.create(Component.literal(MenuText.tr("下一页"))));
			addRenderableWidget(next);
		}

		OrqolConfig config = OrqolConfig.get();
		Box box = page.serverIpField();
		this.orbServerIpInput = new EditBox(this.font, box.x(), box.y(), box.width(), box.height(),
			Component.literal(MenuText.tr("主菜单服务器连接地址")));
		this.orbServerIpInput.setMaxLength(256);
		this.orbServerIpInput.setValue(config.beyondServerIp == null ? "" : config.beyondServerIp);
		this.orbServerIpInput.setResponder(value -> {
			String trimmed = value.trim();
			if (!ServerAddress.isValidAddress(trimmed)) {
				return;
			}
			OrqolConfig current = OrqolConfig.get();
			if (!trimmed.equals(current.beyondServerIp)) {
				current.beyondServerIp = trimmed;
				current.save();
			}
		});
		addRenderableWidget(this.orbServerIpInput);

		Box apiBox = page.apiKeyField();
		this.orbApiKeyInput = new com.orqol.client.SecretBox(this.font, apiBox.x(), apiBox.y(), apiBox.width(), apiBox.height(),
			Component.literal("API Key"));
		this.orbApiKeyInput.setMaxLength(512);
		boolean personal = config.selectedMode() == OrqolConfig.TranslationMode.PERSONAL;
		this.orbApiKeyInput.setEditable(personal);
		this.orbApiKeyInput.setValue(!personal || config.chatAiApiKey == null ? "" : config.chatAiApiKey);
		if (!personal) this.orbApiKeyInput.setHint(Component.literal(
				config.selectedMode() == OrqolConfig.TranslationMode.FREE ? MenuText.pick("免费在线", "Free online") : MenuText.pick("仅本地", "Local only")));
		this.orbApiKeyInput.setResponder(value -> saveOrbApiKey(value.trim()));
		this.orbApiKeyInput.setTooltip(Tooltip.create(
			Component.literal(personal ? MenuText.tr(com.orqol.lang.TranslationApi.Provider.of(config.chatAiEndpoint).title) + MenuText.pick(" · 密钥即时保存，留空仅用本地翻译", " · Saved immediately. Leave blank for local translation.") : config.selectedMode() == OrqolConfig.TranslationMode.FREE && config.freeService != null
				? MenuText.tr(config.freeService.title) + MenuText.pick(" · 请在「翻译接口 → 免费在线」管理", " · Manage under Translation API → Free online") : MenuText.pick("在「翻译接口」选择在线服务", "Select a service in Translation API"))));
		addRenderableWidget(this.orbApiKeyInput);
		updateOrbFieldVisibility();
	}

	/**
	 * 底部右侧的 API Key 直接保存入口：与 {@link ChatAiScreen} 里的 Key 共用同一配置字段。
	 * 这里只改 Key，保留汉化总开关状态；聊天 AI 与拍卖行搜索都会立即看到新值。
	 */
	private void saveOrbApiKey(String value) {
		OrqolConfig current = OrqolConfig.get();
		if (current.selectedMode() != OrqolConfig.TranslationMode.PERSONAL) return;
		String old = current.chatAiApiKey == null ? "" : current.chatAiApiKey;
		if (value.equals(old)) {
			return;
		}
		synchronized (current) { current.chatAiApiKey = value; }
		current.save();
		LinguaPort.refreshChatAiSettings();
		Lang.invalidateTranslationCaches();
	}

	private void updateOrbFieldVisibility() {
		boolean onOrbPage = this.currentTab == BeyondSettingsLayout.Tab.ORB;
		if (this.orbServerIpInput != null) {
			boolean visible = OrqolConfig.get().beyondMainMenu && onOrbPage;
			this.orbServerIpInput.setVisible(visible);
			if (!visible && this.orbServerIpInput.isFocused()) {
				this.clearFocus();
			}
		}
		if (this.orbApiKeyInput != null) {
			this.orbApiKeyInput.setVisible(onOrbPage);
			if (!onOrbPage && this.orbApiKeyInput.isFocused()) {
				this.clearFocus();
			}
		}
	}

	private void addSlider(Field field, double min, double max,
			DoubleSupplier value, DoubleConsumer setter, String narration, DoubleFunction<String> format) {
		addRenderableWidget(new OptionSlider(field, min, max, value, setter, narration, format));
	}

	private void selectTab(BeyondSettingsLayout.Tab tab) {
		Minecraft minecraft = this.minecraft;
		if (minecraft == null) {
			return;
		}
		if (isNativeTab(tab)) {
			if (tab == this.currentTab && !effectsOpen) {
				return;
			}
			effectsOpen = false;
			this.currentTab = tab;
			// 页签点击发生在 Screen 遍历子控件的过程中，延后到本 tick 末尾重建，避免边遍历边清空。
			minecraft.execute(() -> {
				if (minecraft.gui.screen() == this) {
					this.rebuildWidgets();
				}
			});
			return;
		}
		switch (tab) {
			case MODS -> openMods();
			default -> {
			}
		}
	}

	private void openLanguage() {
		openScreen(new LanguageSelectScreen(this, this.minecraft.options, this.minecraft.getLanguageManager()));
	}

	private void openResourcePacks() {
		Minecraft minecraft = this.minecraft;
		Screen opener = this;
		openScreen(new PackSelectionScreen(
			minecraft.getResourcePackRepository(),
			repository -> {
				minecraft.options.updateResourcePacks(repository);
				minecraft.options.save();
				minecraft.gui.setScreen(opener);
			},
			minecraft.getResourcePackDirectory(),
			Component.translatable("resourcePack.title")));
	}

	private void openSkinCustomization() {
		openScreen(new SkinCustomizationScreen(this, this.minecraft.options));
	}

	private void openMoreVideoOptions() {
		openScreen(new VideoSettingsScreen(this, this.minecraft, this.minecraft.options));
	}

	private void openMoreSoundOptions() {
		openScreen(new SoundOptionsScreen(this, this.minecraft.options));
	}

	private void openKeyBindsScreen() {
		openScreen(new KeyBindsScreen(this, this.minecraft.options));
	}

	private void openMods() {
		this.minecraft.options.save();
		RealmsUi.openMods(this);
	}

	private void openScreen(Screen next) {
		this.minecraft.options.save();
		this.minecraft.gui.setScreen(next);
	}

	private void goBack() {
		if (effectsOpen) {
			showEffects(false);
			return;
		}
		this.minecraft.options.save();
		this.minecraft.gui.setScreen(this.parent == null ? new TitleScreen() : this.parent);
	}

	@Override
	public void removed() {
		// 拖动时实时预览，离开设置页时才写入配置。
		if (this.pauseShadeChanged) {
			OrqolConfig.get().save();
			this.pauseShadeChanged = false;
		}
		super.removed();
	}

	@Override
	public void onClose() {
		goBack();
	}

	private static Texture tabTexture(BeyondSettingsLayout.Tab tab, boolean active) {
		String name = active ? tab.activeIcon() : tab.icon();
		if (MenuText.english()) return new Texture(OrQol.id(TEXTURE_ROOT + "en/" + name + ".png"), 111 + BeyondSettingsLayout.EN_EXTRA, 17);
		return new Texture(OrQol.id(TEXTURE_ROOT + name + ".png"), 111, 17);
	}

	private static String percentage(double value) {
		return Math.round(value * 100.0D) + "%";
	}

	private static double round2(double value) {
		return Math.round(value * 100.0D) / 100.0D;
	}

	private void drawOrbPageState(GuiGraphicsExtractor graphics) {
		var page = this.orbLayout;
		float scale = this.layout.scale();
		if (OrqolConfig.get().beyondMainMenu) {
			BeyondNativeText.left(graphics, this.font, BeyondSettingsOrbLayout.SERVER_IP_LABEL,
				page.serverIpLabel(), scale);
		}
		BeyondNativeText.left(graphics, this.font, BeyondSettingsOrbLayout.API_KEY_LABEL,
			page.apiKeyLabel(), scale);
		if (this.orbConfigPages > 1) {
			String text = "第 " + (this.orbConfigPage + 1) + " / " + this.orbConfigPages + " 页";
			BeyondNativeText.centered(graphics, this.font, text, page.pageIndicator(), scale);
		}
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		if (this.minecraft.level == null) {
			RealmsUi.background(graphics, this.width, this.height, 0x99000000);
		} else {
			RealmsUi.pauseBackground(graphics, this.width, this.height);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		drawPanel(graphics, this.layout.leftPanel());
		drawPanel(graphics, this.layout.rightPanel());
		float scale = this.layout.scale();
		boolean english = MenuText.english();
		float headerScale = english ? scale : 1.25F * scale;
		String title = switch (this.currentTab) {
			case VIDEO -> effectsOpen ? "模组特效" : (english ? "视频页标题" : BeyondNativeLabels.HEADER_VIDEO);
			case MUSIC -> english ? "音乐页标题" : BeyondNativeLabels.HEADER_MUSIC;
			case ACCESSIBILITY -> BeyondNativeLabels.HEADER_ACCESSIBILITY;
			case CONTROLS -> english ? "控制页标题" : BeyondNativeLabels.HEADER_CONTROLS;
			case ORB -> BeyondNativeLabels.HEADER_ORB;
			default -> BeyondNativeLabels.HEADER_CHAT;
		};
		BeyondNativeText.left(graphics, this.font, english ? "游戏设置" : BeyondNativeLabels.HEADER_SETTINGS,
			this.layout.headerSettings(), headerScale);
		var grid = BeyondSettingsLayout.grid(width, height);
		boolean video = this.currentTab == BeyondSettingsLayout.Tab.VIDEO;
		BeyondNativeText.left(graphics, this.font, title,
			video ? grid.box(251, 75, 88, 13) : this.layout.headerPage(), headerScale);
		if (effectsOpen) {
			BeyondNativeText.centered(graphics, this.font, MenuText.pick("点击插画打开原设置", "Select a card for settings"),
				grid.box(349, 75, english ? 238 : 182, 13), scale);
		} else if (video) {
			BeyondNativeText.left(graphics, this.font, "画质", this.videoLayout.qualityLabel(), scale);
		} else if (this.currentTab == BeyondSettingsLayout.Tab.ORB) {
			drawOrbPageState(graphics);
		}
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		drawTabLabels(graphics);
	}

	/** 每层向内收同一个整数像素宽度，宽面板不会把两侧的描边拉粗。 */
	private void drawPanel(GuiGraphicsExtractor graphics, Box panel) {
		int stroke = this.layout.border();
		fill(graphics, panel, 0xFF000000);
		fill(graphics, panel.inset(stroke), 0xFF626262);
		fill(graphics, panel.inset(2 * stroke), 0xFF444444);
	}

	private static void fill(GuiGraphicsExtractor graphics, Box area, int color) {
		graphics.fill(area.x(), area.y(), area.right(), area.bottom(), color);
	}

	private void drawTabLabels(GuiGraphicsExtractor graphics) {
		float scale = this.layout.scale();
		for (var tab : this.layout.tabs()) {
			Box box = tab.box();
			Box label = new Box(box.x() + Math.round(9 * scale), box.y(),
				Math.max(1, box.width() - Math.round(31 * scale)), box.height());
			BeyondNativeText.left(graphics, this.font, tab.tab().narration(), label, scale);
		}
		BeyondNativeText.centered(graphics, this.font, BeyondNativeLabels.BACK_LABEL, this.layout.back(), scale);
	}

	private record Texture(Identifier id, int width, int height) {
	}

	/** 当前分类和悬停分类使用绿色按钮。 */
	private static final class ImageButton extends AbstractWidget {
		private final Texture normal;
		private final Texture hover;
		private final Runnable action;

		private ImageButton(Box box, Texture normal, Texture hover,
				Runnable action, String narration) {
			super(box.x(), box.y(), box.width(), box.height(), Component.literal(MenuText.tr(narration)));
			this.normal = normal;
			this.hover = hover;
			this.action = action;
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
				float partialTick) {
			Texture texture = isHoveredOrFocused() ? this.hover : this.normal;
			if (normal == hover && active && isHoveredOrFocused()) {
				graphics.fill(getX() - 1, getY() - 1, getRight() + 1, getBottom() + 1, 0xffffffff);
			}
			graphics.blit(RenderPipelines.GUI_TEXTURED, texture.id(), getX(), getY(), 0.0F, 0.0F,
				getWidth(), getHeight(), texture.width(), texture.height(),
				texture.width(), texture.height());
		}

		@Override
		public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
			if (!active || !visible || !event.isSelection()) return false;
			playDownSound(Minecraft.getInstance().getSoundManager());
			this.action.run();
			return true;
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			playDownSound(Minecraft.getInstance().getSoundManager());
			this.action.run();
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}

	private static final class OrbToggleRow extends AbstractWidget {
		private final boolean cycle;
		private final Runnable action;
		private final Component display;
		private final BooleanSupplier checked;
		private final BeyondSettingsOrbLayout.Row row;
		private final float pageScale;
		private final long created = net.minecraft.util.Util.getMillis();

		OrbToggleRow(Box box, OrqolConfigScreen.Toggle toggle, float pageScale, Runnable action) {
			super(box.x(), box.y(), box.width(), box.height(),
				Component.literal(toggle.buttonLabel(false)));
			this.action = action;
			this.checked = toggle.get();
			this.cycle = toggle.choice() != null;
			this.display = Lang.cjkComponent(cycle ? toggle.buttonLabel(true) : toggle.compactLabel(), net.minecraft.network.chat.Style.EMPTY);
			this.row = BeyondSettingsOrbLayout.row(box);
			this.pageScale = pageScale;
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
				float partialTick) {
			if (cycle) {
				int side = row.iconH();
				graphics.blit(RenderPipelines.GUI_TEXTURED, ORB_PAGE_NEXT.id(),
					getX() + row.iconX() + (row.iconW() - side) / 2, getY() + row.iconY(),
					0.0F, 0.0F, side, side, 16, 16, 16, 16);
			} else {
				Texture texture = this.checked.getAsBoolean() ? ORB_SWITCH_ON : ORB_SWITCH_OFF;
				graphics.blit(RenderPipelines.GUI_TEXTURED, texture.id(), getX() + row.iconX(), getY() + row.iconY(),
					0.0F, 0.0F, row.iconW(), row.iconH(), texture.width(), texture.height(),
					texture.width(), texture.height());
			}
			Font font = Minecraft.getInstance().font;
			int width = font.width(display);
			float scale = MenuText.english() ? pageScale : row.textScale(width, font.lineHeight);
			float offset = row.scroll(width, scale, net.minecraft.util.Util.getMillis() - created);
			int x = getX() + row.textX();
			float y = getY() + (getHeight() - font.lineHeight * scale) / 2f;
			graphics.enableScissor(x, getY(), x + row.textWidth(), getY() + getHeight());
			var pose = graphics.pose();
			pose.pushMatrix();
			try {
				pose.translate(x - offset, y);
				pose.scale(scale, scale);
				graphics.text(font, display, 0, 0, 0xFFFFFFFF, true);
			} finally {
				pose.popMatrix();
				graphics.disableScissor();
			}
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			playDownSound(Minecraft.getInstance().getSoundManager());
			this.action.run();
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}

	/** 首尾页将不可用的翻页按钮置灰。 */
	private static final class OrbPageArrow extends AbstractWidget {
		private final Texture normal;
		private final Texture dim;
		private final Runnable action;

		private OrbPageArrow(Box box, Texture normal, Texture dim,
				Runnable action, String narration) {
			super(box.x(), box.y(), box.width(), box.height(), Component.literal(MenuText.tr(narration)));
			this.normal = normal;
			this.dim = dim;
			this.action = action;
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
				float partialTick) {
			Texture texture = this.active ? this.normal : this.dim;
			graphics.blit(RenderPipelines.GUI_TEXTURED, texture.id(), getX(), getY(),
				0.0F, 0.0F, getWidth(), getHeight(), texture.width(), texture.height(),
				texture.width(), texture.height());
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			if (!this.active) {
				return;
			}
			playDownSound(Minecraft.getInstance().getSoundManager());
			this.action.run();
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}

	/** 文字和控件共享位置，但只让原有开关和滑杆接收输入。 */
	private abstract static class OptionField extends AbstractWidget {
		protected final Field field;
		private final Component label;

		OptionField(Field field, String name) {
			super(field.control().x(), field.control().y(), field.control().width(), field.control().height(),
				Component.literal(MenuText.tr(name)));
			this.field = field;
			this.label = BeyondNativeText.label(name);
		}

		protected void drawText(GuiGraphicsExtractor graphics, String value) {
			BeyondNativeText.field(graphics, Minecraft.getInstance().font, this.field, this.label, value);
		}
	}

	private static final class OptionToggle extends OptionField {
		private final BooleanSupplier checked;
		private final Runnable action;

		private OptionToggle(Field field, BooleanSupplier checked, Runnable action,
				String narration) {
			super(field, narration);
			this.checked = checked;
			this.action = action;
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
				float partialTick) {
			boolean on = this.checked.getAsBoolean();
			drawText(graphics, this.field.value() == null ? null : BeyondSettingsControlsLayout.toggleModeText(on));
			Texture texture = on ? CHECK_ACTIVE
				: isHoveredOrFocused() ? CHECK_HOVER : CHECK_NORMAL;
			graphics.blit(RenderPipelines.GUI_TEXTURED, texture.id(), getX(), getY(), 0.0F, 0.0F,
				getWidth(), getHeight(), texture.width(), texture.height(),
				texture.width(), texture.height());
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			playDownSound(Minecraft.getInstance().getSoundManager());
			this.action.run();
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}

	/** Chat 页滑块：外观来自官方 slider 素材，数值直接写入 Minecraft Options。 */
	private static final class OptionSlider extends OptionField {
		private final double min;
		private final double max;
		private final DoubleSupplier value;
		private final DoubleConsumer setter;
		private final DoubleFunction<String> format;

		private OptionSlider(Field field, double min, double max,
				DoubleSupplier value, DoubleConsumer setter, String narration, DoubleFunction<String> format) {
			super(field, narration);
			this.min = min;
			this.max = max;
			this.value = value;
			this.setter = setter;
			this.format = format;
		}

		private int handleWidth() {
			// FancyMenu 的 slider_v2 无论轨道多宽，手柄都是原版 8px 宽（随界面缩放）。
			return Math.max(1, Math.round(8.0F * this.field.scale()));
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
				float partialTick) {
			// FancyMenu SliderElement 的 range 滑块走原版 widget/slider 精灵，手柄默认 8px 宽。
			Identifier track = isHoveredOrFocused() ? SLIDER_HIGHLIGHTED_SPRITE : SLIDER_SPRITE;
			graphics.blitSprite(RenderPipelines.GUI_TEXTURED, track, getX(), getY(),
				getWidth(), getHeight());

			int handleWidth = handleWidth();
			double current = this.value.getAsDouble();
			drawText(graphics, this.format.apply(current));
			double progress = (current - this.min) / (this.max - this.min);
			progress = Math.max(0.0D, Math.min(1.0D, progress));
			int handleX = getX() + (int) (progress * (getWidth() - handleWidth));
			Identifier handle = isHoveredOrFocused()
				? SLIDER_HANDLE_HIGHLIGHTED_SPRITE : SLIDER_HANDLE_SPRITE;
			graphics.blitSprite(RenderPipelines.GUI_TEXTURED, handle, handleX, getY(),
				handleWidth, getHeight());
		}

		private void updateFromMouse(double mouseX) {
			int travel = Math.max(1, getWidth() - handleWidth());
			double progress = (mouseX - getX()) / travel;
			progress = Math.max(0.0D, Math.min(1.0D, progress));
			double raw = this.min + progress * (this.max - this.min);
			double rounded = Math.max(this.min, Math.min(this.max, round2(raw)));
			if (Math.abs(rounded - this.value.getAsDouble()) > 1.0E-9D) {
				this.setter.accept(rounded);
			}
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			playDownSound(Minecraft.getInstance().getSoundManager());
			updateFromMouse(event.x());
		}

		@Override
		protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
			updateFromMouse(event.x());
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}
}
