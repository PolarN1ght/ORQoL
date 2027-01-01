package com.orqol.client;

import com.orqol.gui.MenuText;
import com.orqol.gui.RealmsScreen;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import com.linguafranca.LinguaConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * OR+ 设置界面：逐项开关本模组自带功能，默认值就是当前代码里的默认值。
 *
 * <p>打开方式：{@code /orqol config}。所有开关即时生效并写回 config/orqol.json，
 * 汉化与聊天翻译共用 P 键和命令使用的总开关。
 */
public final class OrqolConfigScreen extends RealmsScreen {
	/** 单个 OR+ 开关条目；供本界面和 ESC 设置里的 OR+ 页共用同一份目录。 */
	public record Toggle(String label, String description, java.util.function.BooleanSupplier get, Runnable flip,
			java.util.function.Supplier<String> choice) {
		public Toggle(String label, String description, java.util.function.BooleanSupplier get, Runnable flip) {
			this(label, description, get, flip, null);
		}

		public String buttonLabel(boolean compact) {
			String text = compact ? compactLabel() : MenuText.tr(label);
			if (choice != null) return text + MenuText.pick("：", " ") + choice.get();
			return text + (get.getAsBoolean() ? MenuText.pick("：开", " On") : MenuText.pick("：关", " Off"));
		}
        public Component tooltip() {
			if (choice != null) return Component.literal(buttonLabel(false) + "\n" + description);
            if (MenuText.english()) return Component.literal(MenuText.tr(label) + (get.getAsBoolean() ? " (On)" : " (Off)") + "\n" + MenuText.tr(description));
            return Component.literal(label + (get.getAsBoolean() ? "（已开启）" : "（已关闭）") + "\n" + description);
        }

		public String compactLabel() {
			return MenuText.english() ? MenuText.tr(label) : ConfigPageLayout.shortName(label);
		}
	}

	private int page;
	private final Screen parent;

	public OrqolConfigScreen() {
		this(null);
	}

	public OrqolConfigScreen(Screen parent) {
		super(Component.literal("OR+ 设置"));
		this.parent = parent;
	}

	/** 返回一份新的 OR+ 开关目录；标签、顺序与本界面完全一致。 */
	public static List<Toggle> toggleCatalog() {
		return buildToggles();
	}

	private static List<Toggle> buildToggles() {
		List<Toggle> list = new ArrayList<>();
		list.add(new Toggle("汉化与聊天翻译", "翻译服务器界面、物品说明和聊天内容。聊天翻译还受翻译服务配置影响。", () -> OrqolConfig.get().langEnabled, Lang::toggle));
		list.add(new Toggle("本地学习库", "在本机保存并复用译文，遇到相同内容时减少重复翻译。", () -> OrqolConfig.get().langCache, () -> flip(cfg -> cfg.langCache = !cfg.langCache)));
		list.add(new Toggle("大字形支持", "支持服务器资源包中的超大字形，避免菜单背景和图标缺失。切换后建议重载资源。", () -> OrqolConfig.get().largeGlyphs, () -> flip(cfg -> cfg.largeGlyphs = !cfg.largeGlyphs)));
		list.add(new Toggle("玩家名保护", "翻译时尽量保留玩家名，避免名字被当作普通单词翻译。", () -> OrqolConfig.get().nameProtection, () -> flip(cfg -> cfg.nameProtection = !cfg.nameProtection)));

		list.add(new Toggle("火箭 HUD", "在屏幕上显示火箭靴的剩余燃料。", () -> OrqolConfig.get().rocketHudEnabled, () -> flip(cfg -> cfg.rocketHudEnabled = !cfg.rocketHudEnabled)));
		list.add(new Toggle("提交清单 HUD", "在屏幕上列出每日提交任务所需的材料和数量。", () -> OrqolConfig.get().streakHudEnabled, () -> {
			flip(cfg -> cfg.streakHudEnabled = !cfg.streakHudEnabled);
			if (OrqolConfig.get().streakHudEnabled) {
				// 与 Z 键开关同一行为：打开时主动静默拉一次清单（不弹界面）。
				com.orqol.client.StreakTasks.requestIfStale();
			}
		}));
		list.add(new Toggle("提交清单自动请求", "清单需要更新时自动向服务器发送 /streaks。关闭后可手动打开任务菜单刷新。", () -> OrqolConfig.get().streakAutoRequest, () -> flip(cfg -> cfg.streakAutoRequest = !cfg.streakAutoRequest)));
		list.add(new Toggle("Jacko 收购提示", "从 Twiggy 获得情报后，在右上角显示五天的收购顺序。隐藏或到期后恢复提交清单。", () -> OrqolConfig.get().jackoHudEnabled, () -> flip(cfg -> cfg.jackoHudEnabled = !cfg.jackoHudEnabled)));
		list.add(new Toggle("命令宏", "允许通过绑定的快捷键执行你保存的命令。命令会发送给服务器。", () -> OrqolConfig.get().commandMacrosEnabled, () -> flip(cfg -> cfg.commandMacrosEnabled = !cfg.commandMacrosEnabled)));
		list.add(new Toggle("背包导航栏", "在背包界面显示常用菜单的快捷入口。", () -> OrqolConfig.get().inventoryNavigator, () -> flip(cfg -> cfg.inventoryNavigator = !cfg.inventoryNavigator)));
		list.add(new Toggle("配方快捷查询", "加载 JEI 或 REI 时使用其快捷键。两者都未加载时，默认 R 向服务器查配方、U 查用途。此开关也控制 REI 的起源图鉴入口。", () -> OrqolConfig.get().recipeLookup, () -> flip(cfg -> cfg.recipeLookup = !cfg.recipeLookup)));
		list.add(new Toggle("OR+ 主菜单", "使用 OR+ 的游戏主菜单。关闭后恢复原有主菜单。", () -> OrqolConfig.get().beyondMainMenu, () -> flip(cfg -> cfg.beyondMainMenu = !cfg.beyondMainMenu)));
		list.add(new Toggle("OR+ 暂停菜单", "按 Esc 时显示 OR+ 暂停菜单及内置设置页。", () -> OrqolConfig.get().beyondPauseMenu, () -> flip(cfg -> cfg.beyondPauseMenu = !cfg.beyondPauseMenu)));
		list.add(new Toggle("OR+ 加载画面", "使用 OR+ 的资源加载画面。", () -> OrqolConfig.get().beyondLoadingScreen, () -> flip(cfg -> cfg.beyondLoadingScreen = !cfg.beyondLoadingScreen)));
		list.add(new Toggle("OR+ 连接/断开界面", "使用 OR+ 的连接进度和断开连接页面。", () -> OrqolConfig.get().beyondConnectScreens, () -> flip(cfg -> cfg.beyondConnectScreens = !cfg.beyondConnectScreens)));
		list.add(new Toggle("命令补全", "输入聊天内容时，用 @ 补全玩家名，用英文冒号补全表情。", () -> OrqolConfig.get().autoCompletion, () -> flip(cfg -> cfg.autoCompletion = !cfg.autoCompletion)));
		list.add(new Toggle("剔除优化", "跳过视野外的展示实体等不需要绘制的内容。发现模型异常消失时可关闭排查。", () -> OrqolConfig.get().cullingOptimization, () -> flip(cfg -> cfg.cullingOptimization = !cfg.cullingOptimization)));
		list.add(new Toggle("皮肤缓存修复", "翻页时刷新失效的皮肤缓存，减少头像显示错误或纹理丢失。", () -> OrqolConfig.get().skinCacheRepair, () -> flip(cfg -> cfg.skinCacheRepair = !cfg.skinCacheRepair)));
		list.add(new Toggle("强制无边框全屏", "全屏时使用覆盖桌面的无边框窗口，方便切换应用。", () -> OrqolConfig.get().forceBorderlessFullscreen, () -> flip(cfg -> cfg.forceBorderlessFullscreen = !cfg.forceBorderlessFullscreen)));
		list.add(new Toggle("可疑方块保护", "降低误挖可疑方块的风险，方便使用刷子考古。", () -> OrqolConfig.get().protectSuspiciousBlocks, () -> flip(cfg -> cfg.protectSuspiciousBlocks = !cfg.protectSuspiciousBlocks)));
		list.add(new Toggle("拍卖成交提示音", "自己的拍卖物品成交时播放提示音。", () -> OrqolConfig.get().auctionPing, () -> flip(cfg -> cfg.auctionPing = !cfg.auctionPing)));
		list.add(new Toggle("快速上架窗口", "潜行右键背包下方的拍卖行，或点击拍卖行的加号。确认后将整组物品换到主手，发送两次上架命令。", () -> OrqolConfig.get().auctionQuickList, () -> flip(cfg -> cfg.auctionQuickList = !cfg.auctionQuickList)));
		list.add(new Toggle("炫彩兼容", "开启光影时重建服务器物品的特殊漆面，减少整件物品变成洋红色等异常。", () -> OrqolConfig.get().finishCompatibility, () -> flip(cfg -> cfg.finishCompatibility = !cfg.finishCompatibility)));
		list.add(new Toggle("雕像着色器修复", "在光影下还原命名雕像各部件的位置和材质，减少雕像消失或错位。", () -> OrqolConfig.get().statueShaderFix, () -> flip(cfg -> cfg.statueShaderFix = !cfg.statueShaderFix)));
		list.add(new Toggle("社交菜单过滤", "在社交菜单中隐藏 NPC、表情等占用玩家列表的虚拟角色。", () -> OrqolConfig.get().socialMenuFilter, () -> flip(cfg -> cfg.socialMenuFilter = !cfg.socialMenuFilter)));
		list.add(new Toggle("过场动画增强", "在以雕刻南瓜触发的过场中锁定鼠标并将视野固定为 70。", () -> OrqolConfig.get().cutsceneEnhancements, () -> flip(cfg -> cfg.cutsceneEnhancements = !cfg.cutsceneEnhancements)));
		list.add(new Toggle("自定义物品 ID", "开启高级物品提示（F3+H）后显示服务器物品的真实 ID，方便区分使用相同原版物品的不同道具。", () -> OrqolConfig.get().customItemIds, () -> flip(cfg -> cfg.customItemIds = !cfg.customItemIds)));
		list.add(new Toggle("起源方块右键优化", "自定义方块右键总开关。关闭后按原版交互，停止模拟潜行、即时预览和快速放置。平滑破坏单独控制。", () -> OrqolConfig.get().customBlockItemPass, () -> flip(cfg -> cfg.customBlockItemPass = !cfg.customBlockItemPass)));
		list.add(new Toggle("智能主副手交互", "工具和建筑方块冲突时优先剥皮、刷取、鱼桶存取或家具编辑。长按不转为放置，松开重按可重新选择，主动潜行绕过。", () -> OrqolConfig.get().smartBlockHands, () -> flip(cfg -> cfg.smartBlockHands = !cfg.smartBlockHands)));
		list.add(new Toggle("建筑放置模拟潜行", "只在确认能贴着起源建筑方块放置时模拟潜行。工具、桶和工作站按原样交互。", () -> OrqolConfig.get().customBlockServerSneak, () -> flip(cfg -> cfg.customBlockServerSneak = !cfg.customBlockServerSneak)));
		list.add(new Toggle("自定义方块即时预览", "进服时自动匹配音符盒方块外观，主副手均可首次预览。未知外观按服务器放置结果学习。", () -> OrqolConfig.get().customBlockInstantPlace, () -> flip(cfg -> cfg.customBlockInstantPlace = !cfg.customBlockInstantPlace)));
		list.add(new Toggle("快速连续放置", "贴着起源建筑方块成功放置或显示预览后缩短右键间隔。", () -> OrqolConfig.get().customBlockFastPlace, () -> flip(cfg -> cfg.customBlockFastPlace = !cfg.customBlockFastPlace)));
		list.add(new Toggle("自定义方块平滑破坏", "按材质和工具显示挖掘裂纹。自定义音符盒等服务器确认后才消失，进度为零时仅估算裂纹。关闭后使用原版逻辑。", () -> OrqolConfig.get().customBlockBreakSmooth, () -> flip(cfg -> cfg.customBlockBreakSmooth = !cfg.customBlockBreakSmooth)));
		list.add(new Toggle("交互请求提醒", "收到传送、交易、私聊或被人提及时，在右上角显示通知并播放提示音。", () -> OrqolConfig.get().interactionAlerts, () -> flip(cfg -> cfg.interactionAlerts = !cfg.interactionAlerts)));
		list.add(new Toggle(MenuText.pick("气球宝箱提醒", "Balloon Crate Alerts"),
			MenuText.pick("给空中的气球宝箱描边，右上角持续显示方位、水平距离和高低差，直到气球被击落或消失。",
				"Outline airborne balloon crates and show their direction, distance and height until they pop or disappear."),
			() -> OrqolConfig.get().balloonAlerts, () -> flip(cfg -> cfg.balloonAlerts = !cfg.balloonAlerts)));
		list.add(new Toggle("聊天频道固定", "记住选中的聊天频道或私聊对象，发言时自动补上对应的命令前缀。", () -> OrqolConfig.get().chatChannelsEnabled, () -> flip(cfg -> cfg.chatChannelsEnabled = !cfg.chatChannelsEnabled)));
		list.add(new Toggle("邀请确认弹窗", "收到传送、交易、好友、领域或组队邀请时显示确认窗口。", () -> OrqolConfig.get().requestPopupEnabled, () -> flip(cfg -> cfg.requestPopupEnabled = !cfg.requestPopupEnabled)));
		// —— OR Stash 0.5.9 纯客户端功能 ——
		list.add(new Toggle("单价 Lore", "在成组物品的价格下方显示每件的平均价格，方便比较。", () -> OrqolConfig.get().pricePerItem, () -> flip(cfg -> cfg.pricePerItem = !cfg.pricePerItem)));
		list.add(new Toggle("动作拥有提示", "在动作代币说明中标注是否已拥有，依据服务器返回的 /gesture 命令补全判断。", () -> OrqolConfig.get().gestureLore, () -> flip(cfg -> cfg.gestureLore = !cfg.gestureLore)));
		list.add(new Toggle("饰品拥有提示", "在饰品说明中标注是否已拥有，结果取决于已读取的饰品信息。", () -> OrqolConfig.get().cosmeticLore, () -> flip(cfg -> cfg.cosmeticLore = !cfg.cosmeticLore)));
		list.add(new Toggle("作物星级", "在物品格左上角用星星显示作物品质。", () -> OrqolConfig.get().cropStars, () -> flip(cfg -> cfg.cropStars = !cfg.cropStars)));
		list.add(new Toggle("特殊颜色 Lore", "在可染色物品的说明中标明是否为特殊颜色。", () -> OrqolConfig.get().specialColorLore, () -> flip(cfg -> cfg.specialColorLore = !cfg.specialColorLore)));
		list.add(new Toggle("表情选择器", "打开聊天时提供表情选择入口，点选即可插入表情。", () -> OrqolConfig.get().emojiPicker, () -> flip(cfg -> cfg.emojiPicker = !cfg.emojiPicker)));
		list.add(new Toggle("快捷设家", "名称随区域变化，滚轮切换编号，各区域分别记忆。左键设家，Shift 加左键删除，右键查看列表。操作会发送服务器命令。", () -> OrqolConfig.get().quickSethome, () -> flip(cfg -> cfg.quickSethome = !cfg.quickSethome)));
		list.add(new Toggle("移除聊天指示条", "隐藏聊天消息旁的指示条，仅改变显示效果。", () -> OrqolConfig.get().removeChatIndicators, () -> flip(cfg -> cfg.removeChatIndicators = !cfg.removeChatIndicators)));
		list.add(new Toggle("屏蔽 Genie 广告和提示音", "隐藏 Genie 随机推送的商店广告，并屏蔽对应提示音。", () -> OrqolConfig.get().hideGenieStoreAds, () -> flip(cfg -> cfg.hideGenieStoreAds = !cfg.hideGenieStoreAds)));
		list.add(new Toggle("队伍消息提示音", "收到队伍聊天消息时播放提示音。", () -> OrqolConfig.get().partyPing, () -> flip(cfg -> cfg.partyPing = !cfg.partyPing)));
		list.add(new Toggle("乐谱节奏补偿", "缓冲约 0.28 秒，按节奏对齐同拍音，保留原有音高。手动演奏也会延迟，想即时听音时可关闭。", () -> OrqolConfig.get().smoothInstruments, () -> flip(cfg -> cfg.smoothInstruments = !cfg.smoothInstruments)));
		list.add(new Toggle("主播模式", "隐藏部分位置和领域信息，包括相关界面和 Discord 状态。不会遮挡所有聊天或个人信息。", () -> OrqolConfig.get().streamerMode, () -> flip(cfg -> cfg.streamerMode = !cfg.streamerMode)));
		list.add(new Toggle("刷子大图预览", "刷可疑方块到第二阶段时，放大显示里面的物品。可用 /orqol brush 调整位置和大小。", () -> OrqolConfig.get().bigSusItem, () -> flip(cfg -> cfg.bigSusItem = !cfg.bigSusItem)));
		list.add(new Toggle("自定义方块中键选取", "对准自定义方块按选取键（默认鼠标中键），尝试选中背包里对应的物品。", () -> OrqolConfig.get().blockPicker, () -> flip(cfg -> cfg.blockPicker = !cfg.blockPicker)));
		list.add(new Toggle("服务器资源包顺序记忆", "记住服务器资源包与本地资源包的排列顺序，重新连接时尝试恢复。", () -> OrqolConfig.get().resourcePackOrder, () -> flip(cfg -> cfg.resourcePackOrder = !cfg.resourcePackOrder)));
		list.add(new Toggle("自动启用 OR 资源包", "服务器资源包设为询问时，自动接受 Origin Realms 的资源包。明确禁用时仍不加载。", () -> OrqolConfig.get().autoAcceptOriginServerPacks, () -> flip(cfg -> cfg.autoAcceptOriginServerPacks = !cfg.autoAcceptOriginServerPacks)));
		list.add(new Toggle("Discord 状态（需 App ID）", "向 Discord 提供游戏状态，好友可能看到你的活动。需要先设置应用 ID。", () -> OrqolConfig.get().discordRichPresence, () -> flip(cfg -> cfg.discordRichPresence = !cfg.discordRichPresence)));
		list.add(new Toggle(MenuText.pick("主城无损优化", "Hub optimization"), MenuText.pick(
			"仅在主城复用展示物和阴影的计算结果，减少临时对象。保留当前视距和投影设置。切换后下一帧生效。",
			"Reuse display and shadow calculations in the hub and reduce temporary allocations. Keeps your current range and shadow settings. Takes effect next frame."),
			() -> OrqolConfig.get().cityDisplayReuse, () -> flip(cfg -> cfg.cityDisplayReuse = !cfg.cityDisplayReuse)));
		list.add(new Toggle(MenuText.pick("主城极限优化", "Hub Extreme"),
			CityDisplayMode.description(OrqolConfig.get().itemDisplayViewRangeScale),
			() -> CityDisplayMode.selected(OrqolConfig.get()) != CityDisplayMode.ORIGINAL,
			() -> flip(CityDisplayMode::advance), () -> CityDisplayMode.selected(OrqolConfig.get()).caption()));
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
		List<Toggle> toggles = buildToggles();
		ConfigPageLayout layout = ConfigPageLayout.fit(width, height);
		int perColumn = layout.rows();
		int buttonWidth = layout.buttonWidth();
		int totalWidth = layout.width();
		int left = (this.width - totalWidth) / 2;
		page = Math.min(page, (toggles.size() - 1) / layout.pageSize());
		int start = page * layout.pageSize();
		int end = Math.min(start + layout.pageSize(), toggles.size());
		for (int i = start; i < end; i++) {
			Toggle toggle = toggles.get(i);
			int index = i - start;
			int column = index / perColumn;
			int row = index % perColumn;
			int x = left + column * (buttonWidth + ConfigPageLayout.GAP);
			int y = layout.top() + row * ConfigPageLayout.STEP;
			String label = toggle.buttonLabel(true);
			Button.Builder builder = Button.builder(Component.literal(label), button -> {
				toggle.flip().run();
				rebuildWidgets();
			}).bounds(x, y, buttonWidth, 20);
			builder.tooltip(Tooltip.create(toggle.tooltip()));
			addRenderableWidget(builder.build());
		}

		int bottom = this.height - 32;
		if (page > 0) {
			addRenderableWidget(Button.builder(Component.literal(MenuText.tr("上一页")), b -> {
				page--;
				rebuildWidgets();
			}).bounds(left, bottom, 70, 20).build());
		}
		if (end < toggles.size()) {
			addRenderableWidget(Button.builder(Component.literal(MenuText.tr("下一页")), b -> {
				page++;
				rebuildWidgets();
			}).bounds(left + totalWidth - 70, bottom, 70, 20).build());
		}
		addRenderableWidget(Button.builder(Component.literal(MenuText.tr("完成")), b -> onClose())
			.bounds(left + totalWidth / 2 - 50, bottom, 100, 20).build());
		int third = Math.min(110, (totalWidth - 8) / 3);
		addRenderableWidget(Button.builder(Component.literal(MenuText.tr("翻译接口")), b -> {
			Minecraft client = Minecraft.getInstance();
			if (client != null && client.gui != null) {
				client.gui.setScreen(new ChatAiScreen(this));
			}
		}).bounds(left, bottom - 24, third, 20).build());
		addRenderableWidget(Button.builder(Component.literal(MenuText.tr("配方按键")), b ->
			Minecraft.getInstance().gui.setScreen(new RecipeKeysScreen(this)))
			.bounds(left + (totalWidth - third) / 2, bottom - 24, third, 20).build());
		addRenderableWidget(Button.builder(Component.literal(MenuText.tr("服务器 IP")), b -> {
			Minecraft client = Minecraft.getInstance();
			if (client != null && client.gui != null) {
				client.gui.setScreen(new com.orqol.gui.BeyondServerIpScreen(this));
			}
		}).bounds(left + totalWidth - third, bottom - 24, third, 20).build());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(this.font, getTitle(), this.width / 2, 16, 0xFFFFFFFF);
	}

	@Override
	public void onClose() {
		Minecraft client = Minecraft.getInstance();
		if (client != null && client.gui != null) {
			client.gui.setScreen(parent);
		}
	}
}
