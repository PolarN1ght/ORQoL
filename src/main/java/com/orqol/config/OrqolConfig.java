package com.orqol.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.orqol.OrQol;
import com.orqol.chat.ChatOrbLayout;
import com.orqol.lang.FreeService;
import com.orqol.net.OrState;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Small user-editable config file, written to {@code config/orqol.json}. */
public final class OrqolConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static OrqolConfig instance;

	/** Whether the rocket boots charge indicator is drawn at all. */
	public boolean rocketHudEnabled = true;
	/** Extra vertical shift of the indicator, in 10px steps. Positive moves it further up. */
	public int rocketHudRowOffset = 0;
	/** Extra horizontal shift of the indicator, in pixels. */
	public int rocketHudXOffset = 0;
	/** Draw a sample row even without rocket boots, useful to check placement. */
	public transient boolean rocketHudPreview = false;
	/**
	 * 每日连续任务（{@code /streaks}）的提交清单 HUD。
	 *
	 * <p>在提交界面打开时把「要交的物品 + 已交/需要」抄下来，界面关掉后继续显示；要求刷新时
	 * 跟着更新。快捷键在「按键绑定」里，{@code /orqol streak on|off} 也能开关。
	 */
	public boolean streakHudEnabled = true;
	/** Twiggy 提供情报后，在右上角优先显示 Jacko 五天的收购顺序。 */
	public boolean jackoHudEnabled = true;

	/** 展示实体（item_display）接管：动作部件、命名雕像、剔除盒。关掉可完全退回原版渲染。 */
	public boolean displayOverride = true;

	/**
	 * 是否参与「Origin Realms Enhanced」握手。**默认关闭**：
	 * 握手成功后服务端会改用 enhanced 通道下发部分数据，我们只实现了一部分协议，
	 * 结果是服务端粒子收不到（装 OR+ 后大量粒子消失、卸载即恢复）。
	 */
	public boolean enhancedHandshake = true;

	/**
	 * 交互请求提醒：有人 TP/TPA/TPAHERE 我、@ 我、向我发起交易或私聊时，
	 * 右上角弹一个原版成就样式的提示框并播放提示音。
	 */
	public boolean interactionAlerts = true;
	public boolean balloonAlerts = true;

	/** 聊天频道固定（牌子、菜单、私聊固定、/chat 拦截）。 */
	public boolean chatChannelsEnabled = true;

	/** 交互请求确认弹窗（TPA/交易/好友/领域/组队）。 */
	public boolean requestPopupEnabled = true;
	/**
	 * 进服后是否自动发一次 {@code /streaks} 拉清单。
	 * 默认 **false**：服务端会真的把界面弹出来，闪现几秒且经常关不掉（用户实测）。
	 */
	public boolean streakAutoRequest = false;
	/** 提交清单左上角的 x；负数表示自动贴右上角。 */
	public int streakHudX = -1;
	/** 提交清单左上角的 y。 */
	public int streakHudY = 6;
	/** Attach a sample item to the local player's back, useful to check the back swag layer. */
	public transient boolean backSwagPreview = false;
	/** Whether pressing a macro key sends its server command. */
	public boolean commandMacrosEnabled = true;
	/** 背包底部的 12 个快捷入口，只在 Origin Realms 显示。 */
	public boolean inventoryNavigator = true;
	// 保留既有配置键，升级时沿用玩家的选择。
	public boolean beyondMainMenu = true;
	public boolean beyondPauseMenu = true;
	// 0 关闭，10 与背包的暗色遮罩一致。独立于原版模糊选项。
	public int beyondPauseShade = 10;
	public boolean beyondLoadingScreen = true;
	public boolean beyondConnectScreens = true;
	/** 主菜单「起源领域」按钮的直连地址。 */
	public String beyondServerIp = "play.originrealms.com";
	/**
	 * Tight culling boxes for item-display decorations (ported from OR Stash's "model optimization"):
	 * decorations that are off screen are no longer submitted.
	 */
	public boolean cullingOptimization = true;
	/** 仅在起源群岛缩短物品展示实体的视距并关闭投影。离开主城时保留开关选择。 */
	public boolean mainCityPerformanceMode = false;
	/** 仅在起源群岛省略物品展示实体的光影投影，不缩放视距。 */
	public boolean skipCityDisplayShadows = false;

	public boolean mainCityPerformanceActive() {
		return mainCityPerformanceMode && OrState.inOriginIsles();
	}

	public boolean skipDisplayShadows() {
		return (mainCityPerformanceMode || skipCityDisplayShadows) && OrState.inOriginIsles();
	}

	/** 主城性能模式下的 item_display 视距倍率；1.0=关闭缩放，0.25=视距缩到四分之一。 */
	public double itemDisplayViewRangeScale = 0.25D;
	/**
	 * 主城无损优化（默认开启）——只去掉重复/无收益的工作，不缩放视距、不关阴影、不隐藏可见内容：
	 * A) 有模型包围盒的 noCulling Display 真正参与视锥剔除；B) 按同步数据变化缓存物品展示的 glowing / 名牌可见 /
	 * Display 视距的 SynchedEntityData 读取；C) extract 时跳过 Interaction 这类无可见内容的实体。
	 * 三个子开关只为逐项 A/B，正常游玩用总开关即可。
	 */
	public boolean mainCityLosslessOptimization = true;
	public boolean losslessCulling = true;
	public boolean losslessEntityCache = true;
	public boolean cityDisplayReuse = true;
	public boolean losslessNoopSkip = true;
	/**
	 * 主城无损优化 D：静态 item_display 的 ItemFeatureRenderer 顶点变换预烘焙缓存。
	 * 仅当 pose 矩阵、BakedQuad 列表、tint、光照完全一致时复用上一帧结果；行走/转视角时自动未命中。
	 * 2026-12-21 两版实测均为负收益（详见基线 §120），默认关闭。
	 */
	public boolean losslessGeometryCache = false;
	/** 面片级 CPU 背面预剔除（主 pass、FoilType.NONE、RenderType 本身 cull=true 时生效）。 */
	public boolean losslessQuadCulling = true;
	/** 同一次面片提交内复用背面测试已计算的顶点；不跨帧或跨 pass。 */
	public boolean losslessReuseQuadPositions = true;
	/** 同样的面片预剔除也用于 Iris 阴影 pass（阴影相机；默认 false，实验开关）。 */
	public boolean losslessQuadCullingShadow = false;
	/** T4 CPU mesh-cluster 预剔除：按 16×16×16 区块簇先测 frustum，整簇不可见时跳过簇内实体。 */
	public boolean losslessClusterCulling = false;
	/** T5 Hi-Z/遮挡原型：相机中心射线打到方块时把 display 判不可见；缓存到相机移动或 0.5s 后重算。 */
	public boolean losslessHiZOcclusion = false;
	/** T6 VSM 静态阴影缓存的先导试验：每个 Iris 阴影 pass 只渲染一半（隔帧复用上一帧 shadow target）。 */
	public boolean losslessShadowTemporalCache = false;
	/**
	 * A 的剔除后收尾：每帧只检查一次玩家是否骑乘，没骑时跳过每个被剔实体的 hasIndirectPassenger。
	 * 实测（消除每调用 config 查找后）ON 78.5/79.0 vs OFF 77.8/80.3，无收益；默认关闭。
	 */
	public boolean losslessPassengerScan = false;
	/**
	 * Switches off Minecraft's exclusive fullscreen on startup. Exclusive mode freezes this setup as
	 * soon as the window loses focus (opening a folder, alt-tab); borderless looks identical.
	 */
	public boolean forceBorderlessFullscreen = true;
	/**
	 * 领域界面翻页后头像变空的修复（默认开启）。
	 *
	 * <p>翻页时把这些玩家的皮肤缓存条目丢掉并重新请求一次；纹理视图已经关闭的条目再兜底成默认皮肤，
	 * 避免整格空白。原来的判断是这段修复自己引起了头像消失，所以默认关闭。
	 *
	 * <p>2026-11-28 的对照实验推翻了这个判断：把 OR+ 整个停掉（jar 改名 .disabled）后重启进服，
	 * 翻到第 4 页以后 18 个格子依旧全是空槽底，而头颅物品与 profile 都在。也就是说这是原版 /
	 * ImmediatelyFast 的皮肤纹理缓存问题，不是 OR+ 触发的，所以修复改为默认开启；
	 * /orqol skins off 仍然可以整套关掉。
	 */
	public boolean skinCacheRepair = true;

	/** OpenAI 兼容的 chat/completions 地址。 */
	public String chatAiEndpoint = "https://api.deepseek.com/chat/completions";
	/** 模型名。 */
	public String chatAiModel = "deepseek-flash";
	/** API Key；留空即不发送。 */
	public String chatAiApiKey = "";

	public enum TranslationMode { LOCAL, FREE, PERSONAL }
	public volatile FreeService freeService = FreeService.MYMEMORY;
	public Map<String,String> freeServiceKeys = new LinkedHashMap<>();
	public synchronized String freeKey(FreeService service) {
		if (service == null || service == FreeService.MYMEMORY || freeServiceKeys == null) return "";
		String value = freeServiceKeys.get(service.name());
		return value == null ? "" : value.strip();
	}
	public synchronized void selectFreeService(FreeService service, String key) {
		if (service == null) throw new IllegalArgumentException();
		if (freeServiceKeys == null) freeServiceKeys = new LinkedHashMap<>();
		if (service != FreeService.MYMEMORY) {
			if (key == null || key.isBlank()) freeServiceKeys.remove(service.name());
			else freeServiceKeys.put(service.name(), key.strip());
		}
		service.reset();
		freeService = service;
	}
	/** Null only for pre-9.3.2 configurations. An existing key keeps the old behavior. */
	public volatile TranslationMode translationMode;
	public TranslationMode selectedMode() {
		var mode = translationMode;
		return mode != null ? mode : (chatAiApiKey == null || chatAiApiKey.isBlank()
				? TranslationMode.LOCAL : TranslationMode.PERSONAL);
	}
	public boolean onlineTranslation() {
		return translationEnabled() && switch (selectedMode()) {
			case LOCAL -> false;
			case FREE -> freeService == FreeService.MYMEMORY || !freeKey(freeService).isEmpty();
			case PERSONAL -> chatAiApiKey != null && !chatAiApiKey.isBlank();
		};
	}

	/**
	 * 一键安全模式：关掉 OR+ 的所有运行时行为，只保留 mod 注册与资源。
	 *
	 * <p>用来二分排查「领域界面翻页后头像消失」：如果安全模式下头像不再消失，就逐组打开来定位；
	 * 如果安全模式仍然消失，说明问题在资源注册（字体/资源包）而不是运行时代码。
	 */
	public volatile boolean safeMode = false;

	/** 客户端汉化：把服务器发来的英文文本按字典替换成中文。 */
	public volatile boolean langEnabled = true;
	public boolean translationEnabled() { return langEnabled && !safeMode; }
	/** FF14 式固定聊天频道：global / local / party。 */
	public String chatChannel = "global";
	/** 私聊固定对象；非空时普通发言自动补 /msg 前缀。 */
	public String chatDmTarget = "";
	/**
	 * 玩家名保护：把「自己 + Tab 列表 + 下面的 protectedNames」记成已知名字，整串命中时不翻译；
	 * 同时纯命令 / 网址 / @提及 整条不翻。默认开。
	 */
	public boolean nameProtection = true;
	/**
	 * 本地查词缓存 + 分服词表（照 lingua-franca 的 TranslationEngine 第 3/4 层）：
	 * 命中即零 token；AI 补翻过的译文也写回这里，下次直接读。
	 */
	public boolean langCache = true;
	/** 保留旧正则句式（默认关）。关掉后只有纯数字行还走数值句式，其余按 LF 查表。 */
	public boolean legacyPatterns = false;
	/**
	 * 大字形独立纹理（P5）：位图字体里超过原版 256×256 图集的字形改走专用纹理，
	 * 否则会被静默画成 5px 缺字方块。没有大字形时零成本；默认开。
	 */
	public boolean largeGlyphs = true;
	/** 额外强制保护的玩家名（大小写不敏感）。 */
	public String[] protectedNames = new String[0];
	/** Master switch for custom right-click handling. Off restores vanilla input and previews. */
	public boolean customBlockItemPass = true;
	/** Resolve a verified tool/build conflict once, before vanilla tries either hand. */
	public boolean smartBlockHands = true;
	/** Simulate sneak only for verified placements against building surfaces. */
	public boolean customBlockServerSneak = true;
	/** Preview known Polymer blocks. Real BlockItems use vanilla prediction. */
	public boolean customBlockInstantPlace = true;
	/** Skip the click delay only after a placement changed the target. */
	public boolean customBlockFastPlace = true;
	/** Use pack materials for mining feedback. The server removes custom note blocks. */
	public boolean customBlockBreakSmooth = true;
	/** Learn custom item models from server replies at the matching placement position. */
	public boolean customBlockPredict = true;
	/**
	 * Archaeology protection: while a shovel is held, suspicious sand / suspicious gravel is not broken,
	 * and neither is the block directly underneath one (that is the support that keeps it from falling
	 * and being destroyed). Sneaking overrides it. {@code /orqol protect off} disables it.
	 */
	public boolean protectSuspiciousBlocks = true;
	/**
	 * Origin Realms carries furniture colour in the items firework_explosion component and the pack's
	 * models tint themselves from it. Neutralising that tint shows the model's own texture colours
	 * instead of the server-chosen dye ({@code /orqol tint on}).
	 */
	public boolean neutralizeFireworkTint = false;
	/**
	 * 服务端动作身体部件的微调量，单位是方块。
	 *
	 * <p>服务端把每截身体编码成 item_display 的平移量，客户端只能自己把模型摆回身上；
	 * 不同动作/资源包版本的手感可能差一点，这里是玩家自己微调用的。
	 */
	public double gestureOffsetX = 0.0;
	/** 实测 Origin Realms 的动作部件整体偏上 0.2 格时与头部对齐。 */
	public double gestureOffsetY = 0.2;
	public double gestureOffsetZ = 0.0;
	/** 动作部件的缩放倍数（1.0 = 原尺寸）。 */
	public double gestureScale = 1.0;
	/** 盔甲架姿态插值：服务端摆姿势做的动画不再一顿一顿。 */
	/** 聊天补全增强：@ 只提示玩家、: 只提示表情，未打冒号时不混入表情。 */
	public boolean autoCompletion = true;
	/** 过场优化：戴雕刻南瓜时 FOV 固定 70、锁住鼠标。 */
	public boolean cutsceneEnhancements = true;
	/** 隐藏 tooltip 时显示 OR 的真实物品 id（Polymer id）而不是底子物品 id。 */
	public boolean customItemIds = true;
	/**
	 * 合成书可合成判断按物品真实身份（Polymer id / custom_model_data）而不是底子物品：
	 * 否则背包里一张纸（PMC 自定义方块）会让所有纸系自定义配方都亮成可合成。
	 * 关掉后恢复原版按物品类型的判断。仅在 Origin Realms 生效，安全模式下自动关闭。
	 */
	public boolean recipeBookCustomItems = true;
	/** Container-only shortcuts. SDL scancodes, independent of world key mappings. */
	public boolean recipeLookup = true;
	public int recipeKey = com.mojang.blaze3d.platform.InputConstants.KEY_R;
	public int usesKey = com.mojang.blaze3d.platform.InputConstants.KEY_U;
	/** 社交界面过滤掉表情/NPC 等假玩家。 */
	public boolean socialMenuFilter = true;
	/** 自己的拍卖成交时播放提示音。 */
	public boolean auctionPing = true;
	/**
	 * 快速上架：潜行右键背包底栏的拍卖行，或点击拍卖行的「+」。
	 *
	 * <p>确认后把物品换到主手，间隔发两次 {@code /auction 价格}（服务器第二次才真正上架）。
	 */
	public boolean auctionQuickList = true;
	/**
	 * 光影下的「漆面」兼容：服务端资源包用核心着色器画漆面，Iris 开启时这些着色器被替换，
	 * 漆面控制色会被当普通 tint 相乘（整件洋红）。开启后由 OR+ 把漆面烘焙到运行时图集再提交。
	 */
	public boolean finishCompatibility = true;
	/** 诊断用：把漆面图集导出为 logs/orqol_finish_atlas_raw.bin，检查烘焙内容是否正确。 */
	/**
	 * 光影下的命名雕像：把服务端资源包着色器丢掉的位移与材质补回来。
	 *
	 * <p>服务端把雕像做成 6 个 {@code item_display} 的 {@code player_head}，部位与身体偏移编进
	 * {@code transformation.translation.y}（{@code -(8192 + 256*slot) + 身体偏移}），由资源包的
	 * {@code entity} 核心着色器把顶点搬回原位、把头颅 UV 重映射到对应部位、并量化成石灰调色板。
	 * Iris 换掉核心着色器后这几步全丢，整座雕像在光影下消失。
	 *
	 * <p>开启后（默认）由 OR+ 接管：补回位移，改用玩家模型部件绘制，贴图按同一套算法烘焙成石灰。
	 * 关掉即回到「光影下雕像消失」的原状，用于对照或出问题时回退。
	 */
	public boolean statueShaderFix = true;

	// -------------------------------------------------------------------------
	// OR Stash 0.5.9 纯客户端功能移植（不依赖 orstash.com 账号体系）。
	// 行为参考 OR Stash 的设置项；所有开关都只在 Origin Realms 上生效。
	// -------------------------------------------------------------------------

	/** 堆叠物品的 tooltip 在 Price 行后面追加单价。 */
	public boolean pricePerItem = true;
	/** 动作代币的 tooltip 显示该动作是否已经拥有（用 /gesture 的命令补全判断）。 */
	public boolean gestureLore = true;
	/** 从衣橱同步饰品的拥有状态。 */
	public boolean cosmeticLore = true;
	/** 作物槽位左上角显示品质星。 */
	public boolean cropStars = true;
	/** 可染色物品的 tooltip 显示是否属于特殊颜色。 */
	public boolean specialColorLore = true;
	/** 打开聊天时提供 ORB 的 Faces / Symbols 表情选择面板（原 OR Stash 的搜索面板已删）。 */
	public boolean emojiPicker = true;
	/** ORB 聊天栏「快捷设家」按钮：左键 /sethome、Shift+左键 /delhome、右键 /homes、滚轮换家号。 */
	public boolean quickSethome = true;
	/** 未识别位置时使用的家名前缀。切换区域不改写这个值。 */
	public String quickHomeName = "home";
	/** 未知位置沿用旧编号。旧配置没有区域信息，不能把旧编号套到所有区域。 */
	public int quickHomeNumber = 1;
	/** 只保存滚轮选过的固定区域前缀，不保存玩家名或原始地名。 */
	private Map<String, Integer> quickHomeNumbers;

	private int quickHomeNumberFor(String region) {
		if (region == null) return OrState.HOMES.number(quickHomeName, quickHomeNumber);
		Integer saved = quickHomeNumbers == null ? null : quickHomeNumbers.get(region);
		return OrState.HOMES.number(region, saved == null ? ChatOrbLayout.HOME_MIN : saved);
	}

	public String quickHomeLabel() {
		String region = ChatOrbLayout.homePrefix(OrState.locationOrBar(), null);
		return ChatOrbLayout.homeLabel(region == null ? quickHomeName : region, quickHomeNumberFor(region));
	}

	public boolean scrollQuickHome(double amount) {
		String region = ChatOrbLayout.homePrefix(OrState.locationOrBar(), null);
		int current = quickHomeNumberFor(region);
		int next = ChatOrbLayout.scrollHomeNumber(current, amount);
		if (next == current) return false;
		if (region == null) {
			quickHomeNumber = next;
		} else {
			if (quickHomeNumbers == null) quickHomeNumbers = new LinkedHashMap<>();
			quickHomeNumbers.put(region, next);
		}
		OrState.HOMES.select(ChatOrbLayout.homeLabel(region == null ? quickHomeName : region, next));
		return true;
	}

	/** 去掉聊天消息左侧的灰色/未读指示条（GuiMessageTag）。 */
	public boolean removeChatIndicators = true;
	/** 隐藏 Genie 随机推送的 /store 广告和随附提示音。 */
	public boolean hideGenieStoreAds = true;
	/** 有人发队伍消息时播放提示音。 */
	public boolean partyPing = true;
	/** 在起源服短暂缓冲乐器音，平滑网络抖动。 */
	public boolean smoothInstruments = true;
	/** 主播模式：隐藏领域名（Boss 条/领域传送消息）并遮住 Discord 状态里的名字。 */
	public boolean streamerMode = false;
	/** 用刷子刷可疑方块到第二阶段后，把刷出的物品放大显示在屏幕左侧。 */
	public boolean bigSusItem = true;
	/** 中键选取 Origin Realms 的自定义方块 / 家具对应的物品。 */
	public boolean blockPicker = true;
	/** 记住服务器资源包在资源包列表中的位置，重载时放回原位。 */
	public boolean resourcePackOrder = true;
	/**
	 * 进入 Origin Realms 服务器时自动把该服务器的资源包状态设为 Enabled，跳过“是否使用服务器
	 * 材质包”的询问；仍走正常的服务器资源包下载、加载与生命周期管理。仅在状态为 Prompt 时生效，
	 * 用户手动设为 Disabled 的服务器保持禁用。
	 */
	public boolean autoAcceptOriginServerPacks = true;
	/** 旧版绝对序号，仅保留供回滚。新版本按 orqol-pack-order.json 中的相邻资源包恢复。 */
	public int serverPackOrderPosition = -1;
	/** 刷子大图预览的缩放（0.0–10.0）和位置（left / crosshair / right）。 */
	public double bigSusItemScale = 4.0;
	public String bigSusItemPosition = "left";
	/**
	 * Discord Rich Presence。默认关闭：需要先在 Discord 开发者后台建立自己的 Application，
	 * 把 Application ID 填到 {@link #discordAppId}（或 {@code /orqol discord appid <id>}）。
	 * 不使用 OR Stash 的 Application ID，也不连接它的任何服务。
	 */
	public boolean discordRichPresence = false;
	public String discordAppId = "";
	/**
	 * Server commands fired by the macro keys. The keys themselves are ordinary key binds (see
	 * Options &rarr; Controls); only the command text lives here.
	 */
	public Map<String, String> commandMacros = defaultCommandMacros();

	private static Map<String, String> defaultCommandMacros() {
		Map<String, String> defaults = new LinkedHashMap<>();
		// B 键（宏 navigator）改为服务器总菜单 /?（原先发 /navigator）
		defaults.put("navigator", "?");
		defaults.put("gesture", "gesture");
		defaults.put("spawn", "spawn");
		defaults.put("realm", "realm tp");
		return defaults;
	}

	public static OrqolConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	private static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("orqol.json");
	}

	private static OrqolConfig load() {
		Path path = path();
		if (Files.exists(path)) {
			try {
				var root = com.google.gson.JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
				// 无参构造器提供缺省值。旧分项开关和临时诊断字段不参与反序列化。
				OrqolConfig parsed = GSON.fromJson(root, OrqolConfig.class);
				if (parsed != null) {
					if (parsed.translationMode == null) parsed.translationMode = parsed.selectedMode();
					if ("deepseek-chat".equalsIgnoreCase(parsed.chatAiModel)
							&& com.orqol.lang.TranslationApi.Provider.of(parsed.chatAiEndpoint)
							== com.orqol.lang.TranslationApi.Provider.DEEPSEEK) {
						parsed.chatAiModel = "deepseek-flash";
					}
					if (!root.equals(GSON.toJsonTree(parsed))) parsed.save();
					return parsed;
				}
			} catch (Exception e) {
				OrQol.LOGGER.warn("[ORQoL] failed to read {}, using defaults", path, e);
			}
		}
		OrqolConfig defaults = new OrqolConfig();
		// Only first launch opts into the free route. A read error must not enable online translation.
		defaults.translationMode = Files.notExists(path) ? TranslationMode.FREE : TranslationMode.LOCAL;
		defaults.save();
		return defaults;
	}

	public void save() {
		Path path = path();
		try {
			Files.createDirectories(path.getParent());
			Files.writeString(path, GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (IOException e) {
			OrQol.LOGGER.warn("[ORQoL] failed to write {}", path, e);
		}
	}
}
