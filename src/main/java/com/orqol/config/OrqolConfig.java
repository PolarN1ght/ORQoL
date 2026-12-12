package com.orqol.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.orqol.OrQol;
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
	public boolean rocketHudPreview = false;
	/**
	 * 每日连续任务（{@code /streaks}）的提交清单 HUD。
	 *
	 * <p>在提交界面打开时把「要交的物品 + 已交/需要」抄下来，界面关掉后继续显示；要求刷新时
	 * 跟着更新。快捷键在「按键绑定」里，{@code /orqol streak on|off} 也能开关。
	 */
	public boolean streakHudEnabled = true;

	/** 展示实体（item_display）接管：动作部件、命名雕像、剔除盒。关掉可完全退回原版渲染。 */
	public boolean displayOverride = true;

	/**
	 * 世界文字展示（hologram / text_display）翻译。**默认关闭**：
	 * 服务端资源包的像素字体没有 CJK 字形，译文会被画成白块/乱码（实测整段"粒子"消失就是这么来的）。
	 */
	public boolean textDisplayTranslate = true;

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
	public boolean backSwagPreview = false;
	/** Whether pressing a macro key sends its server command. */
	public boolean commandMacrosEnabled = true;
	/**
	 * Tight culling boxes for item-display decorations (ported from OR Stash's "model optimization"):
	 * decorations that are off screen are no longer submitted.
	 */
	public boolean cullingOptimization = true;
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

	/**
	 * 玩家聊天 / 私聊的 AI 实时翻译（默认关闭）。
	 *
	 * <p>只处理玩家对话与私聊；NPC 对话仍然走 OR+ 词典（DialogScreen 与 service 端面板），
	 * 不进这条通道。开着但没填 {@link #chatAiApiKey} 时不会发出任何请求。
	 * 译文以 {@code [译] …} 新起一行，原文保留；相同句子命中本地缓存后不再请求。
	 */
	public boolean chatAiEnabled = false;
	/** OpenAI 兼容的 chat/completions 地址。 */
	public String chatAiEndpoint = "https://api.deepseek.com/chat/completions";
	/** 模型名。 */
	public String chatAiModel = "deepseek-chat";
	/** API Key；留空即不发送。 */
	public String chatAiApiKey = "";

	/**
	 * 一键安全模式：关掉 OR+ 的所有运行时行为，只保留 mod 注册与资源。
	 *
	 * <p>用来二分排查「领域界面翻页后头像消失」：如果安全模式下头像不再消失，就逐组打开来定位；
	 * 如果安全模式仍然消失，说明问题在资源注册（字体/资源包）而不是运行时代码。
	 */
	public boolean safeMode = false;

	/** 客户端汉化：把服务器发来的英文文本按字典替换成中文。 */
	public boolean langEnabled = true;
	/** FF14 式固定聊天频道：global / local / party。 */
	public String chatChannel = "global";
	/** 私聊固定对象；非空时普通发言自动补 /msg 前缀。 */
	public String chatDmTarget = "";
	/** 顶端 HUD 横幅（menus/hud 字体）也翻译成中文；不参与任何位置偏移调整。 */
	public boolean hudBannerTranslate = true;
	/**
	 * 汉化同时记录见过的文本，便于补充词典（/orqol lang dump 导出）。
	 *
	 * <p>Off in the release build: collecting every string the server draws writes a file into the
	 * player's config folder that they have no use for, and the dump command that exports it is not
	 * registered there anyway.
	 */
	public boolean langHarvest = !com.orqol.BuildInfo.release();
	/**
	 * 服务器自绘 Boss 条胶囊里的地名/领域名（{@code boss_bar_1/2/3} 位图字体）改用「掩码隐藏 +
	 * 按原 ascent 重绘中文」（移植自 lingua-franca 的 BossBarOverlay）。
	 *
	 * <p>关掉后走旧的整串替换：中文会按默认 ascent 画在原坐标，胶囊里的文字可能下坠 2–4 像素。
	 */
	public boolean bossBarOverlay = true;
	/**
	 * 右上角通知弹窗（{@code toast_1}/{@code toast_2} 位图字体）改用「掩码隐藏 + 按原 ascent 重绘中文」。
	 *
	 * <p>关掉后走旧的整串替换：中文会按默认 ascent 画在原坐标，可能跑出胶囊。
	 */
	public boolean toastOverlay = true;
	/**
	 * 世界内 2× 方块提示框（{@code generated:block_tooltip/lineN}）改用「重建行 + 紫框 + 中文」重绘。
	 *
	 * <p>关掉后这条提示保持英文（它的排版/边框由贴图瓦片拼成，整串替换会散架）。
	 */
	/**
	 * 世界浮空提示框是否由 ORQoL 自己重绘。
	 * 默认 **false**：重绘会打乱排版/颜色；改为按 LF 的方式翻译 TextDisplay 组件，交给原版渲染。
	 */
	public boolean worldTooltipOverlay = false;
	/**
	 * 木牌整牌翻译：逐行查词典 → 按 90px 折行 → 总行数超过 4 行就保持英文（绝不裁字）。
	 *
	 * <p>只换渲染层返回值，不写 {@code SignText.messages}，编辑/保存/点击命令零影响。
	 */
	public boolean signTranslate = true;
	/**
	 * 容器标题/侧栏说明框的取证探针（默认关）：开启后把每次见到的标题字形签名追加到
	 * {@code config/orqol-ui.txt}，用于实现 P2 时核对字体路径与码位，不改变任何绘制。
	 */
	public boolean uiProbe = false;
	/**
	 * 调试指标：打开后翻译层异常会附完整栈（默认关，避免日志被栈刷爆）。
	 */
	public boolean debugMetrics = false;
	/**
	 * 玩家名保护：把「自己 + Tab 列表 + 下面的 protectedNames」记成已知名字，整串命中时不翻译；
	 * 同时纯命令 / 网址 / @提及 整条不翻。默认开。
	 */
	public boolean nameProtection = true;
	/**
	 * 容器界面标题 / {@code journal_r*} 正文就地重绘（P2 保守版）：掩码隐藏英文、按原基线画中文，
	 * 不重画边框瓦片；中文超宽(>8px)就保留英文。**默认关闭**，先看效果再决定是否默认开。
	 */
	public boolean containerTitleOverlay = true;
	/**
	 * 侧边说明框（{@code menus/note} 瓦片 {@code U+A210..A227} 拼出来的紫框）的译文覆盖。
	 *
	 * <p>与 {@link #containerTitleOverlay} 分开：只处理**带框体瓦片的说明框**，
	 * 容器标题/头部保持英文（用户 2026-12-08 的要求）。框体瓦片本身不碰，
	 * 只把框内文字掩码隐藏并在原行位置重画中文。
	 */
	public boolean menuNoteOverlay = true;
	/**
	 * 本地查词缓存 + 分服词表（照 lingua-franca 的 TranslationEngine 第 3/4 层）：
	 * 命中即零 token；AI 补翻过的译文也写回这里，下次直接读。
	 */
	public boolean langCache = true;
	/** 保留旧正则句式（默认关）。关掉后只有纯数字行还走数值句式，其余按 LF 查表。 */
	public boolean legacyPatterns = false;
	/** 未命中的界面文本交给后台 AI 补翻（默认关；用 chatAiEndpoint / chatAiApiKey）。 */
	public boolean langAiFallback = true;
	/**
	 * 大字形独立纹理（P5）：位图字体里超过原版 256×256 图集的字形改走专用纹理，
	 * 否则会被静默画成 5px 缺字方块。没有大字形时零成本；默认开。
	 */
	public boolean largeGlyphs = true;
	/** 额外强制保护的玩家名（大小写不敏感）。 */
	public String[] protectedNames = new String[0];
	/**
	 * Origin Realms builds every decorative block out of a note block, and a note block eats the
	 * right-click, so blocks can never be placed against furniture. With this on, right-clicking such
	 * a block with something in hand runs the item instead (place the block, use the item).
	 */
	public boolean customBlockItemPass = true;
	/**
	 * The server decides whether a note block eats the click, so the client also tells it "I am
	 * sneaking" for that one interaction (an input packet before the use packet, the real input right
	 * after). Nothing else changes; {@code /orqol interact sneak off} keeps the spoof off.
	 */
	public boolean customBlockServerSneak = true;
	/**
	 * Latency compensation 1: place the block on the client immediately after a furniture click, even
	 * if the client's own interaction did not change the world, so the block is visible at once. The
	 * server's block update replaces it; an unconfirmed guess is rolled back after 5 s.
	 */
	public boolean customBlockInstantPlace = true;
	/**
	 * Latency compensation 2: skip the 4 tick right-click cooldown when placing blocks against
	 * furniture, so holding the button keeps building.
	 */
	public boolean customBlockFastPlace = true;
	/**
	 * Breaking a custom block sometimes makes the server answer "gone" (or "different state") first,
	 * which shows as instant break + block reappearing + progress restarting. With this on, such an
	 * answer is held back for a few frames while the attack button is held, so the progress keeps
	 * running; the server state is applied right after.
	 */
	public boolean customBlockBreakSmooth = true;
	/**
	 * Origin Realms custom block items are sticks with a Polymer id, so the client cannot place
	 * anything itself and the block only appears after a round trip. With this on the server's block
	 * state is learned per item id and reused for an instant local preview.
	 */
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
	 * 服务端动作（手势）身体部件的微调量，单位是方块。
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
	/** 社交界面过滤掉表情/NPC 等假玩家。 */
	public boolean socialMenuFilter = true;
	/** 自己的拍卖成交时播放提示音。 */
	public boolean auctionPing = true;
	/**
	 * 快速上架：拍卖界面点「+」格子时打开 OR+ 自己的上架窗口（拖物品 + 输价格 + 确认）。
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
	public boolean finishAtlasDump = false;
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
				// 关键：Gson 反序列化时，文件里**缺失**的字段一律保持 Java 默认值（boolean = false），
				// 而不是类里写的 `= true`。所以任何「配置生成之后才新增的开关」都会静默失效
				// （2026-12-08 实证：3.4.14 的 orqol.json 缺 nameProtection，P6 实际是关的）。
				// 这里先用默认实例把缺失字段补齐，再反序列化；补过字段就顺手写回磁盘让用户看得见。
				com.google.gson.JsonElement root = com.google.gson.JsonParser.parseString(
					Files.readString(path, StandardCharsets.UTF_8));
				if (root != null && root.isJsonObject()) {
					com.google.gson.JsonObject object = root.getAsJsonObject();
					OrqolConfig defaults = new OrqolConfig();
					boolean filled = false;
					for (java.lang.reflect.Field field : OrqolConfig.class.getDeclaredFields()) {
						if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
							continue;
						}
						if (object.has(field.getName())) {
							continue;
						}
						try {
							object.add(field.getName(), GSON.toJsonTree(field.get(defaults)));
							filled = true;
						} catch (Throwable ignored) {
							// 拿不到默认值就让它保持缺省，不影响其它字段
						}
					}
					OrqolConfig parsed = GSON.fromJson(object, OrqolConfig.class);
					if (parsed != null) {
						// 用户要求：实时翻译（聊天 AI）与汉化共用一个开关，加载时以 langEnabled 为准。
						parsed.chatAiEnabled = parsed.langEnabled;
						if (filled) {
							parsed.save();
						}
						return parsed;
					}
				} else {
					OrqolConfig parsed = GSON.fromJson(root, OrqolConfig.class);
					if (parsed != null) {
						return parsed;
					}
				}
			} catch (Exception e) {
				OrQol.LOGGER.warn("[ORQoL] failed to read {}, using defaults", path, e);
			}
		}
		OrqolConfig defaults = new OrqolConfig();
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
