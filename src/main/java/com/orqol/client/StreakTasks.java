package com.orqol.client;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import com.orqol.OrQol;
import com.orqol.blocks.OrqolGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 读取「每日连续任务」提交界面（{@code /streaks}）里要求提交的材料与数量。
 *
 * <p>这个界面是服务端画的一个容器：里面摆着 3 件（有时更多）需要提交的物品，每件物品的 lore
 * 里写着进度（形如 {@code 12/64}）。界面一关容器就没有了，所以这里在界面打开期间把物品和数量
 * 抄一份留在客户端内存里，{@link com.orqol.hud.StreakHud} 才能在关闭界面后继续显示。
 *
 * <p>识别不依赖标题的具体文字（英文服/本地化/以后改名都不会失效）：只要一个容器里同时出现
 * 3 件以上「lore 带 {@code 已交/需要} 计数」的物品，就当成提交清单。标题带 streak/连续 时
 * 也直接认，方便数量不足 3 件的过渡状态。
 */
public final class StreakTasks {
	/** 一条要求：要提交的物品 + 已交/需要数量。 */
	public record Entry(ItemStack stack, int have, int need) {
		public boolean satisfied() {
			return need > 0 && have >= need;
		}
	}

	/** lore 里的进度："12/64"、"12 / 64"。 */
	private static final Pattern PROGRESS = Pattern.compile("(\\d{1,6})\\s*/\\s*(\\d{1,6})");
	/** 没有斜杠时的兜底："需要 64"、"Required: 64"、"x64"。 */
	private static final Pattern NEED = Pattern.compile(
		"(?:需要|需求|提交|required|require[sd]?|need(?:ed)?)\\D{0,6}(\\d{1,6})",
		Pattern.CASE_INSENSITIVE);
	private static final Pattern TITLE_HINT = Pattern.compile(
		"streak|连续|提交|submit", Pattern.CASE_INSENSITIVE);
	/**
	 * 连续任务界面专属的「标记物品」名字。必须容得下两种译法：词库里 Streak 统一译作
	 * 「连续记录」，早期界面里也出现过「连胜积分」，所以两种都收；英文侧同理。
	 */
	private static final Pattern STREAK_MARKER = Pattern.compile(
		"(?i)streak\\s*(points|score|highscore)|days\\s+until\\s+streak"
			+ "|连胜(积分|最高|重置|分数)|连续记录(积分|最高|重置|分数)");

	private static final int MAX_ENTRIES = 8;
	private static final long SCAN_INTERVAL_MS = 250L;

	private static volatile List<Entry> entries = List.of();
	private static volatile String sourceTitle = "";
	private static volatile long lastUpdated;
	/** 连续多少次扫描没找到材料（用来区分“服务端还没下发”与“真的没有”）。 */
	private static int emptyScans;
	private static long lastScan;
	private static final com.orqol.util.RetryGuard<Screen> scanErrors = new com.orqol.util.RetryGuard<>(1);

	private StreakTasks() {
	}

	private static java.nio.file.Path storePath() {
		try {
			return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir()
				.resolve("orqol-streaks.json");
		} catch (Throwable t) {
			return null;
		}
	}

	/** 缓存只补存判定同类物品所需的组件，避免重启后把自定义物品当成普通纸。 */
	static void saveIdentity(JsonObject json, ItemStack stack) {
		String id = CustomBlockItemPredictor.polymerId(stack);
		if (id != null) json.addProperty("polymerId", id);
		CustomModelData model = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		if (model != null) json.add("model", CustomModelData.CODEC.encodeStart(JsonOps.INSTANCE, model).getOrThrow());
	}

	static void loadIdentity(JsonObject json, ItemStack stack) {
		if (json.has("polymerId")) {
			CompoundTag data = new CompoundTag();
			CompoundTag polymer = new CompoundTag();
			polymer.putString("id", json.get("polymerId").getAsString());
			data.put("$polymer:stack", polymer);
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
		}
		if (json.has("model")) {
			stack.set(DataComponents.CUSTOM_MODEL_DATA,
				CustomModelData.CODEC.parse(JsonOps.INSTANCE, json.get("model")).getOrThrow());
		}
	}

	/** 把当前清单写到 config/orqol-streaks.json，重启后 HUD 还能显示。 */
	public static void save() {
		java.nio.file.Path path = storePath();
		if (path == null) {
			return;
		}
		try {
			com.google.gson.JsonArray array = new com.google.gson.JsonArray();
			for (Entry e : entries) {
				com.google.gson.JsonObject o = new com.google.gson.JsonObject();
				o.addProperty("id", net.minecraft.core.registries.BuiltInRegistries.ITEM
					.getKey(e.stack().getItem()).toString());
				o.addProperty("count", e.stack().getCount());
				o.addProperty("have", e.have());
				o.addProperty("need", e.need());
				o.addProperty("name", e.stack().getHoverName().getString());
				saveIdentity(o, e.stack());
				array.add(o);
			}
			java.nio.file.Files.createDirectories(path.getParent());
			java.nio.file.Files.writeString(path, array.toString(),
				java.nio.charset.StandardCharsets.UTF_8);
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] 保存提交清单失败：{}", t.toString());
		}
	}

	/** 进世界后再构造 ItemStack。26.3 的客户端初始化阶段物品组件还没有绑定。 */
	private static void load() {
		java.nio.file.Path path = storePath();
		if (path == null || !java.nio.file.Files.isRegularFile(path)) {
			return;
		}
		try {
			String text = java.nio.file.Files.readString(path, java.nio.charset.StandardCharsets.UTF_8);
			com.google.gson.JsonArray array = com.google.gson.JsonParser.parseString(text).getAsJsonArray();
			List<Entry> loaded = new ArrayList<>();
			for (com.google.gson.JsonElement el : array) {
				com.google.gson.JsonObject o = el.getAsJsonObject();
				String id = o.get("id").getAsString();
				java.util.Optional<net.minecraft.core.Holder.Reference<net.minecraft.world.item.Item>> ref =
					net.minecraft.core.registries.BuiltInRegistries.ITEM
						.get(net.minecraft.resources.Identifier.parse(id));
				if (ref.isEmpty()) {
					continue;
				}
				ItemStack stack = new ItemStack(ref.get().value(), o.get("count").getAsInt());
				loadIdentity(o, stack);
				String savedName = o.has("name") ? o.get("name").getAsString() : "";
				String liveName = stack.getHoverName().getString();
				if (completedName(savedName) || completedName(liveName)) {
					continue;
				}
				loaded.add(new Entry(stack, o.get("have").getAsInt(), o.get("need").getAsInt()));
			}
			if (!loaded.isEmpty()) {
				entries = List.copyOf(loaded);
				sourceTitle = "缓存";
				OrQol.LOGGER.info("[ORQoL] 已恢复提交清单：{} 件", loaded.size());
			}
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] 读取提交清单失败：{}", t.toString());
		}
	}
	public static List<Entry> entries() {
		return entries;
	}

	public static String sourceTitle() {
		return sourceTitle;
	}

	enum Completion { NONE, ROUND, DAY }

	// 服务端的奖励通知分首轮、中间轮和全天完成三种。单格 Delivered! 和背包数量都不能证明交完一轮。
	static Completion completion(String text) {
		// 服务器新版奖励消息去掉了 have，且把獾币和红宝石拆成了两行。
		if (text.contains("All Tasks Complete!") && text.contains("completed today's tasks!")) {
			return Completion.DAY;
		}
		if (text.contains("Task Complete!") && (text.contains("progressed your streak!")
				|| text.contains("completed task #") && text.contains("Badger Coins"))) {
			return Completion.ROUND;
		}
		return Completion.NONE;
	}

	static final class RoundRefresh {
		private String lastNotice = "";
		private long lastNoticeAt;
		private boolean pending;

		boolean accept(Component message, long now) {
			String text = message.getString();
			Completion result = completion(text);
			if (result == Completion.NONE || ChatOrigin.isPlayerSpeech(message)) return false;
			if (text.equals(lastNotice) && now - lastNoticeAt < 5_000L) return false;
			lastNotice = text;
			lastNoticeAt = now;
			pending = result == Completion.ROUND;
			return true;
		}

		boolean takeIfReady(boolean ready) {
			if (!pending || !ready) return false;
			pending = false;
			return true;
		}
	}

	private static RoundRefresh refresh = new RoundRefresh();

	public static void onSystemMessage(Component message) {
		if (!OrqolGate.isOriginRealms() || !refresh.accept(message, System.currentTimeMillis())) return;
		pendingScans = 0; // 防止刚交完的旧界面又把上一轮写回来。
		if (silentCapture) discardSilentResult = true;
		clear();
	}

	public static void disconnect() {
		scanErrors.clear();
		refresh = new RoundRefresh();
		pendingScans = 0;
		silentCapture = false;
		silentContainerId = -1;
		silentSnapshot = null;
		silentCollectUntil = 0L;
		awaitingAutoClose = false;
		inWorld = false;
		lastAutoRequest = 0L;
	}

	public static void tick(Minecraft minecraft) {
		if (minecraft == null || minecraft.player == null) {
			return;
		}
		long now = System.currentTimeMillis();
		// 不受旧清单的 10 分钟有效期和开关 HUD 的 30 秒限流影响。等服务端关掉提交窗口，
		// 避免命令顶掉用户正在操作的容器，或让静默收包与另一次请求重叠。
		if (refresh.pending && refresh.takeIfReady(canRefresh(minecraft))) {
			lastAutoRequest = now;
			requestSilent();
		}
		if (now - lastScan < SCAN_INTERVAL_MS) {
			return;
		}
		// 静默窗口超时清理（服务端没回容器内容时不至于一直卡住）。
		silentTimeout(now);
		// 静默采集的收集窗口到点：用当前快照结算（首包为空时靠它拿到补发内容）。
		if (silentCapture && silentCollectUntil > 0L && now >= silentCollectUntil) {
			com.orqol.OrQol.LOGGER.info("[ORQoL] 静默采集：收集窗口结束，结算快照");
			finishSilent();
		}
		// 每天登录后自动拉一次清单：进世界约 6 秒、清单为空或已过期时发一次 /streaks。
		// （只在 streakAutoRequest 打开时才真的发，默认关闭；本身只是一次计数器判断。）
		loginAutoRequest(minecraft, now);
		// 常态扫描只在「界面刚打开后的几次补扫」里做：物品是界面打开之后才下发的，
		// 但界面稳定之后没有任何理由每 250ms 再遍历几十个槽位取名字/lore。
		// 对话界面例外：它的正文会原地刷新，开着时按节拍采一次。
		Screen current = minecraft.gui == null ? null : minecraft.gui.screen();
		boolean dialogOpen = current instanceof net.minecraft.client.gui.screens.dialog.DialogScreen<?>;
		if (pendingScans <= 0 && !dialogOpen) {
			return;
		}
		if (pendingScans > 0) {
			pendingScans--;
		}
		lastScan = now;
		if (scanErrors.blocked(current)) return;
		try {
			Screen screen = current;
			// NPC 对话（26.3 dialog）里也可能直接摆着要提交的物品；先试这条路，省掉手动 /streaks。
			if (screen instanceof net.minecraft.client.gui.screens.dialog.DialogScreen<?> dialogScreen) {
				fromDialog(minecraft, dialogScreen);
				scanErrors.success(current);
				// 自动请求回来的若是对话界面（而不是容器），也要按节拍关掉，
				// 否则「进服闪现几秒后关不掉」的就是它。
				if (awaitingAutoClose && ++autoCloseScans >= 8) {
					autoCloseScans = 0;
					awaitingAutoClose = false;
					minecraft.gui.setScreen(null);
					OrQol.LOGGER.info("[ORQoL] 静默采集：关闭自动弹出的对话界面");
				}
				return;
			}
			if (!(screen instanceof AbstractContainerScreen<?> container)) {
				return;
			}
			String title = screen.getTitle() == null ? "" : screen.getTitle().getString();
			AbstractContainerMenu menu = container.getMenu();
			if (menu == null) {
				return;
			}
			net.minecraft.world.Container inventory = minecraft.player.getInventory();
			// 先判断这是不是「连续任务」界面：那里面有一格写着连胜进度（lore: "Streak Highscore"，
			// 译名可能被我们翻成中文，所以名字和 lore 都看，英文优先）。
			if (!isStreakScreen(menu, inventory)) {
				return;
			}
			// 完成状态也要先走完自动关窗：原来这里直接 return，导致「交完之后自动弹出的
			// 窗口」永远不关。
			boolean completed = isCompletedScreen(menu, inventory);
			List<Entry> found = completed ? List.of() : collectRequirements(menu, inventory);
			if (autoClose(awaitingAutoClose, minecraft, found.size(), completed)) {
				awaitingAutoClose = false;
			}
			if (completed) {
				if (!entries.isEmpty()) {
					OrQol.LOGGER.info("[ORQoL] 今日任务已完成，隐藏提交清单");
					clear();
				}
				return;
			}
			if (found.size() >= 3) {
				emptyScans = 0;
				update(found, title);
			} else {
				// 开场那一两帧槽位还是空的（服务端随后才下发），不能立刻就清空；连续几次都
				// 没有材料才算真的没东西可交（交完一轮 / 今天没任务），此时清空让 HUD 隐藏。
				emptyScans++;
				if (emptyScans >= 12 && !entries.isEmpty()) {
					OrQol.LOGGER.info("[ORQoL] 提交清单已清空（界面里没有可提交材料）");
					clear();
				}
			}
		} catch (Throwable t) {
			if (scanErrors.fail(current)) OrQol.LOGGER.warn("[ORQoL] 读取提交清单失败", t);
		}
	}

	private static boolean canRefresh(Minecraft minecraft) {
		return !silentCapture && minecraft.getConnection() != null && minecraft.gui.screen() == null
			&& minecraft.player.containerMenu == minecraft.player.inventoryMenu
			&& minecraft.player.containerMenu.getCarried().isEmpty()
			&& !AuctionQuickList.isBusy() && OrqolGate.isOriginRealms();
	}

	/** 从一件物品的 lore 里读出「已交/需要」，读不出来就返回 null（不是清单物品）。 */
	private static Entry read(ItemStack stack) {
		ItemLore lore = stack.get(DataComponents.LORE);
		if (lore == null) {
			return null;
		}
		List<Component> lines = lore.lines();
		int have = -1;
		int need = -1;
		for (Component line : lines) {
			if (line == null) {
				continue;
			}
			String text = line.getString();
			Matcher progress = PROGRESS.matcher(text);
			if (progress.find()) {
				have = Integer.parseInt(progress.group(1));
				need = Integer.parseInt(progress.group(2));
				break;
			}
		}
		if (need < 0) {
			for (Component line : lines) {
				if (line == null) {
					continue;
				}
				Matcher needMatch = NEED.matcher(line.getString());
				if (needMatch.find()) {
					need = Integer.parseInt(needMatch.group(1));
					have = 0;
					break;
				}
			}
		}
		if (need <= 0) {
			return null;
		}
		return new Entry(stack.copy(), Math.max(have, 0), need);
	}

	private static void update(List<Entry> found, String title) {
		if (sameAs(found)) {
			return;
		}
		entries = List.copyOf(found);
		sourceTitle = title;
		lastUpdated = System.currentTimeMillis();
		save();
		StringBuilder detail = new StringBuilder();
		StringBuilder have = new StringBuilder();
		for (Entry entry : found) {
			detail.append(entry.stack().getHoverName().getString())
				.append('x').append(entry.need()).append(' ');
			if (have.length() > 0) {
				have.append('/');
			}
			have.append(currentHave(entry.stack()));
		}
		OrQol.LOGGER.info("[ORQoL] 提交清单更新：{} 项 需要={} 已交={}（{}）",
			found.size(), detail.toString().trim(), have, title);
	}

	private static boolean sameAs(List<Entry> found) {
		List<Entry> current = entries;
		if (current.size() != found.size()) {
			return false;
		}
		for (int i = 0; i < found.size(); i++) {
			Entry a = current.get(i);
			Entry b = found.get(i);
			if (a.have() != b.have() || a.need() != b.need()
				|| !sameRequirement(a.stack(), b.stack())) {
				return false;
			}
		}
		return true;
	}

	/** 最近一次打开的容器界面快照：标题 + 每个槽位的名字/数量/lore，用来诊断识别不到的原因。 */

	/** 这一屏是不是「连续任务」界面：箱子侧有写着连胜进度/獾的格子。 */
	/**
	 * 这一屏是不是「连续任务」界面。
	 *
	 * <p>只认那一屏专属的文字，绝不能光看「獾 / 连胜」：玩家的仓库箱子里放着獾币，按名字判会把
	 * 箱子内容当成提交清单（0.6.9 的误报）。专属标记有两条，任意一条出现即可：
	 * <ul>
	 *   <li>某格 lore 里写着 {@code Streak Highscore}（连胜最高分）；</li>
	 *   <li>某格名字里写着 {@code Days Until Streak Resets} / {@code 连胜积分}。</li>
	 * </ul>
	 */
	private static boolean isStreakScreen(AbstractContainerMenu menu, net.minecraft.world.Container inventory) {
		for (Slot slot : menu.slots) {
			if (slot == null || slot.container == inventory || slot.getItem().isEmpty()) {
				continue;
			}
			ItemStack stack = slot.getItem();
			// 名字可能已经**被我们翻成中文**了（词库里 Streak 统一译作「连续记录」，
			// 「Current Streak Score」→「当前连续记录积分」），所以译文和原文都要判：
			// 原文直接读 CUSTOM_NAME / ITEM_NAME 组件，绕开 ItemStackTranslateMixin。
			// 只认名字级标记，不认 lore——玩家资料页的 lore 里也有 Streak Highscore（0.7.3 误报过）。
			if (STREAK_MARKER.matcher(stack.getHoverName().getString()).find()
					|| STREAK_MARKER.matcher(rawName(stack)).find()) {
				return true;
			}
		}
		return false;
	}

	/** 未经翻译的名字（mixin 只改 getHoverName，组件本身还是服务端原文）。 */
	private static String rawName(ItemStack stack) {
		Component custom = stack.get(DataComponents.CUSTOM_NAME);
		if (custom != null) {
			return custom.getString();
		}
		Component item = stack.get(DataComponents.ITEM_NAME);
		return item == null ? "" : item.getString();
	}

	/**
	 * 取三件提交材料。
	 *
	 * <p>服务端的界面是把三件材料摆在箱子同一行连续的三个格子里，**没有 lore**，需求数量就是
	 * 那一格的堆叠数（日志实测：slot#30 蜘蛛网 x3、slot#31 骨头 x5、slot#32 下界石英 x2）。
	 * 其它格子要么是纯文字说明（带自定义名字），要么是带 lore 的进度/奖励提示，所以按
	 * 「连续三格有物品且没有 lore」就能稳定挑出来。
	 *
	 * <p>如果哪天服务端改成在 lore 里写 {@code 已交/需要}，那条老路径优先，仍然正确。
	 */
	private static List<Entry> collectRequirements(AbstractContainerMenu menu,
			net.minecraft.world.Container inventory) {
		// 1) 结构优先：材料在界面里就是同一行连续的三个格子（实测 slot 30/31/32）。
		//    这条不受名字改写、lore、Polymer 底子影响，最可靠。
		List<Entry> run = new ArrayList<>();
		int previous = -2;
		for (int i = 0; i < menu.slots.size(); i++) {
			Slot slot = menu.slots.get(i);
			if (slot == null || slot.container == inventory || slot.getItem().isEmpty()) {
				run.clear();
				previous = -2;
				continue;
			}
			String name = slot.getItem().getHoverName().getString();
			String lore = loreText(slot.getItem());
			if (isHintLore(lore) || isDelivered(name)) {
				run.clear();
				previous = -2;
				continue;
			}
			if (i != previous + 1) {
				run.clear();
			}
			run.add(new Entry(slot.getItem().copy(),
				countInInventory(inventory, slot.getItem()), slot.getItem().getCount()));
			previous = i;
			if (run.size() == 3) {
				return new ArrayList<>(run);
			}
		}

		// 2) 退回按名字判：界面上的按钮/标题都是服务器改写显示名的物品，提交材料用物品原名。
		List<Entry> named = new ArrayList<>();
		for (Slot slot : menu.slots) {
			if (slot == null || slot.container == inventory || slot.getItem().isEmpty()) {
				continue;
			}
			ItemStack stack = slot.getItem();
			if (stack.has(DataComponents.CUSTOM_NAME) || stack.has(DataComponents.ITEM_NAME)) {
				continue;
			}
			if (isDelivered(stack.getHoverName().getString())) {
				continue;
			}
			if (isHintLore(loreText(stack))) {
				continue;
			}
			named.add(new Entry(stack.copy(), countInInventory(inventory, stack), stack.getCount()));
			if (named.size() >= 3) {
				return named;
			}
		}
		return List.of();
	}

	/** 自动弹窗的关窗节拍：抓到材料立刻关，否则最多等 8 帧（约 2 秒）。 */
	private static boolean autoClose(boolean awaiting, Minecraft minecraft, int captured,
			boolean completed) {
		if (!awaiting) {
			return false;
		}
		autoCloseScans++;
		// 已完成（今天没东西可交）就别让窗口多留一帧；有材料也立刻关；
		// 只有「未完成但还没下发材料」才等到第 8 帧，避免把刚打开的空界面当成结果。
		if (captured >= 3 || completed || autoCloseScans >= 8) {
			autoCloseScans = 0;
			if (minecraft.player != null) {
				minecraft.player.closeContainer();
				OrQol.LOGGER.info("[ORQoL] 静默采集完成（{} 件），已自动关闭 /streaks 界面", captured);
				return true;
			}
		}
		return false;
	}

	/** 已完成/已送达的占位格：这些不是要交的材料。 */
	private static boolean isDelivered(String name) {
		return name != null && (name.contains("已送达") || name.contains("送达")
			|| name.contains("Delivered") || name.contains("已完成"));
	}

	private static boolean completedName(String name) {
		return name.contains("任务完成") || name.contains("Task Complete")
			|| name.contains("Tasks completed") || name.contains("Completed");
	}

	/** 整屏是不是“今天已经全部交完”的状态。 */
	private static boolean isCompletedScreen(AbstractContainerMenu menu,
			net.minecraft.world.Container inventory) {
		for (Slot slot : menu.slots) {
			if (slot == null || slot.container == inventory || slot.getItem().isEmpty()) {
				continue;
			}
			if (completedName(slot.getItem().getHoverName().getString()) || completedName(rawName(slot.getItem()))) {
				return true;
			}
			String lore = loreText(slot.getItem());
			if (lore.contains("Next available")) {
				return true;
			}
		}
		return false;
	}

	/** 界面提示纸片的 lore 特征（倒计时、接受进度、连胜统计）。 */
	private static boolean isHintLore(String lore) {
		return lore.contains("Time left") || lore.contains("Basic:") || lore.contains("Streak")
			|| lore.contains("Highscore");
	}

	/** 背包里现有的同类物品数量，用来显示「已交/需要」的前半部分。 */
	private static int countInInventory(net.minecraft.world.Container inventory, ItemStack sample) {
		int total = 0;
		for (int i = 0; i < inventory.getContainerSize(); i++) {
			ItemStack stack = inventory.getItem(i);
			if (!stack.isEmpty() && sameRequirement(stack, sample)) {
				total += stack.getCount();
			}
		}
		return total;
	}

	/**
	 * 判断背包里的物品能否算作某条提交需求。
	 *
	 * <p>不能直接用 {@link ItemStack#isSameItemSameComponents}：下界石英、青金石、钻石等
	 * 「盔甲纹饰材料」物品带 {@code minecraft:provides_trim_material}，值是
	 * {@code Holder.Reference}，没有实现值相等——服务端在连胜界面里放的那一件和背包里的同一件
	 * 解析出的引用不是同一个对象，组件比较会判成不同物品（2026-12-14 生产实测：背包 8 个青金石，
	 * HUD 长期 0/8；同日的下界石英 0/2 同理）。所以改为按 **OriginRealms 物品身份** 比较：
	 * 底子物品 + Polymer id（壳 id 与底子相同则视为原版物品）+ custom_model_data。
	 *
	 * <p>反过来也不能退回「只看物品 id」：纸底子自定义物品（霜之碎片/獾币/雕像/工具…）
	 * 靠 Polymer id 与 custom_model_data 区分，这正是 2026-12-13 那个误报的修法。
	 */
	static boolean sameRequirement(ItemStack stack, ItemStack sample) {
		if (stack == null || sample == null || stack.isEmpty() || sample.isEmpty()) {
			return false;
		}
		if (stack.getItem() != sample.getItem()) {
			return false;
		}
		String base = net.minecraft.core.registries.BuiltInRegistries.ITEM
			.getKey(stack.getItem()).toString();
		String a = itemIdentity(CustomBlockItemPredictor.polymerId(stack), base);
		String b = itemIdentity(CustomBlockItemPredictor.polymerId(sample), base);
		if (!Objects.equals(a, b)) {
			return false;
		}
		return Objects.equals(stack.get(DataComponents.CUSTOM_MODEL_DATA),
			sample.get(DataComponents.CUSTOM_MODEL_DATA));
	}

	/** Polymer 给原版物品套的壳（id 与底子同名）等同于原版物品本身。 */
	private static String itemIdentity(String polymerId, String baseId) {
		return polymerId == null || polymerId.equals(baseId) ? baseId : polymerId;
	}

	private static String loreText(ItemStack stack) {
		ItemLore lore = stack.get(DataComponents.LORE);
		if (lore == null) {
			return "";
		}
		StringBuilder out = new StringBuilder();
		for (Component line : lore.lines()) {
			if (line != null) {
				out.append(line.getString()).append('|');
			}
		}
		return out.toString();
	}

	/** 登录自动采集：每个游戏会话只发一次，且清单为空/过期时才发。 */
	private static boolean inWorld;
	private static int joinDelay;
	private static boolean loginRequested;

	private static void loginAutoRequest(Minecraft minecraft, long now) {
		if (minecraft.player == null || minecraft.level == null) {
			inWorld = false;
			joinDelay = 0;
			loginRequested = false;
			return;
		}
		if (!inWorld) {
			inWorld = true;
			joinDelay = 0;
			loginRequested = false;
			if (entries.isEmpty() && !refresh.pending && OrqolGate.isOriginRealms()) load();
		}
		if (loginRequested) {
			return;
		}
		// 默认不再自动请求：服务端会弹出真界面（闪现数秒、经常关不掉）。需要时用
		// `/orqol streak auto on` 打开这个开关。
		if (com.orqol.config.OrqolConfig.get() != null
				&& !com.orqol.config.OrqolConfig.get().streakAutoRequest) {
			loginRequested = true;
			return;
		}
		// 進世界后等 6 秒再发，避开登录时的界面/资源加载阶段。
		if (++joinDelay < 12) {
			return;
		}
		loginRequested = true;
		boolean stale = entries.isEmpty() || now - lastUpdated > 6 * 60 * 60_000L;
		if (!stale) {
			OrQol.LOGGER.info("[ORQoL] 登录自动采集：清单仍是 {{}} 小时内的，跳过", 6);
			return;
		}
		if (!com.orqol.blocks.OrqolGate.isOriginRealms() || minecraft.getConnection() == null) {
			return;
		}
		lastAutoRequest = now;
		OrQol.LOGGER.info("[ORQoL] 登录自动采集：静默请求一次 /streaks（不弹界面）");
		requestSilent();
	}

	/** 上一次自动请求 /streaks 的时刻，和上一次成功采集的时刻。 */
	private static long lastAutoRequest;
	/** 正在等一次自动请求回来的界面：抓到数据后立刻关掉，静默采集不弹窗。 */
	private static volatile boolean awaitingAutoClose;
	/** 自动弹窗已经扫过几帧（没有材料时也要按时关掉）。 */
	private static int autoCloseScans;
	private static final long AUTO_REQUEST_GAP_MS = 30_000L;
	private static final long AUTO_REQUEST_STALE_MS = 10 * 60_000L;

	// ---- 静默采集：在数据包层截取，完全不弹界面 --------------------------------

	/** 静默请求窗口：只拦截返回的 Streaks 菜单及其对应的槽位包。 */
	private static volatile boolean silentCapture;
	private static boolean discardSilentResult;
	private static volatile int silentContainerId = -1;
	private static volatile String silentTitle = "";
	private static volatile long silentSince;
	/** 静默采集的快照：先收下内容包，等补发齐了再解析。 */
	private static volatile List<ItemStack> silentSnapshot;
	/** 收集窗口截止时间：到了就用当前快照结算。 */
	private static volatile long silentCollectUntil;
	private static final long SILENT_COLLECT_MS = 1_200L;
	private static final long SILENT_TIMEOUT_MS = 4_000L;

	/** 界面刚打开后的补扫次数（物品是界面打开后才下发的，扫一次会扑空）。 */
	private static int pendingScans;
	private static final int SCANS_AFTER_OPEN = 4;

	/** 界面打开事件：只在这里排几次补扫，界面稳定后不再常态遍历槽位。 */
	public static void onScreenOpened(Screen screen) {
		scanErrors.clear();
		// 普通箱子与双箱不会是四行的 Streaks 菜单，不为它们反复解析全箱名字和 lore。
		if (screen instanceof net.minecraft.client.gui.screens.inventory.ContainerScreen chest
				&& (chest.getMenu().getRowCount() == 3 || chest.getMenu().getRowCount() == 6)) {
			pendingScans = 0;
			return;
		}
		if (screen instanceof AbstractContainerScreen<?>
				|| screen instanceof net.minecraft.client.gui.screens.dialog.DialogScreen<?>) {
			pendingScans = SCANS_AFTER_OPEN;
			emptyScans = 0;
		}
	}

	/**
	 * 发起一次静默采集：只发命令，**不创建任何界面**。
	 *
	 * <p>原来的做法是让服务端把界面弹出来、扫几帧再关掉，玩家会看到界面闪现。现在改成：
	 * 打开界面包在 {@code handleOpenScreen} 处直接取消，容器内容从
	 * {@code ClientboundContainerSetContentPacket} 里读，读完立刻回关闭包。
	 */
	public static void requestSilent() {
		Minecraft minecraft = Minecraft.getInstance();
		if (silentCapture || refresh.pending || minecraft.getConnection() == null || minecraft.player == null) {
			return;
		}
		silentCapture = true;
		discardSilentResult = false;
		silentContainerId = -1;
		silentTitle = "";
		silentSince = System.currentTimeMillis();
		silentSnapshot = null;
		silentCollectUntil = 0L;
		awaitingAutoClose = false;
		autoCloseScans = 0;
		minecraft.getConnection().sendCommand("streaks");
		OrQol.LOGGER.info("[ORQoL] 静默采集：请求 /streaks（不弹界面）");
	}

	public static boolean silentActive() {
		return silentCapture;
	}

	/** 只拦截 Streaks 的四行菜单，避免刷新途中吞掉玩家打开的箱子。 */
	public static boolean onSilentOpenScreen(int containerId, MenuType<?> type, Component title) {
		if (!silentCapture || silentContainerId >= 0 || type != MenuType.GENERIC_9x4) {
			return false;
		}
		String name = title.getString();
		// 资源包 custom_ui/badges/streaks_main.png 对应的标题字形。
		if (name.indexOf('\uc28f') < 0 && !TITLE_HINT.matcher(name).find()) return false;
		silentContainerId = containerId;
		silentTitle = name;
		OrQol.LOGGER.info("[ORQoL] 静默采集：拦下界面 id={} 标题=\"{}\"", containerId, silentTitle);
		return true;
	}

	public static boolean isSilentContainer(int containerId) {
		return silentCapture && containerId >= 0 && containerId == silentContainerId;
	}

	/**
	 * 容器内容包：**先不关闭**，把快照收下来。
	 *
	 * <p>服务端发来的第一个内容包经常是空的（物品随后才到），之前的写法一收到就回关闭包，
	 * 服务端就不再补发，于是 HUD 永远是空的——只有玩家自己打开界面才看得到数据。
	 * 现在改为：取消这个包（界面不生成），把快照存起来；材料行已齐就立刻结算，
	 * 否则等 1.2 秒内后续的 {@code ContainerSetSlot} 补齐再结算，最后才回关闭包。
	 */
	public static boolean onSilentContainerContent(int containerId, List<ItemStack> items) {
		if (!isSilentContainer(containerId)) {
			return false;
		}
		// 后 36 格是玩家背包，首包只有背包、按钮时仍要等服务端补齐材料。
		silentSnapshot = new ArrayList<>(items.subList(0, Math.min(36, items.size())));
		while (silentSnapshot.size() < 36) silentSnapshot.add(ItemStack.EMPTY);
		if (readyToParse(silentSnapshot)) {
			finishSilent();
		} else {
			silentCollectUntil = System.currentTimeMillis() + SILENT_COLLECT_MS;
		}
		return true;
	}

	static boolean hasMaterialRow(List<ItemStack> items) {
		return items.size() > 32 && !items.get(30).isEmpty() && !items.get(31).isEmpty() && !items.get(32).isEmpty();
	}

	// 换轮时上轮的 Delivered! 占位格可能先到。留出补发窗口，不要把过渡状态当成下一轮。
	static boolean readyToParse(List<ItemStack> items) {
		if (!hasMaterialRow(items)) return false;
		for (int i = 30; i <= 32; i++) {
			if (isDelivered(rawName(items.get(i)))) return completedName(rawName(items.get(12)));
		}
		return true;
	}

	/** 静默窗口内的单格更新：补进快照，凑齐物品就提前结算。 */
	public static void onSilentContainerSlot(int slot, ItemStack stack) {
		if (!silentCapture || silentSnapshot == null) {
			return;
		}
		if (slot < 0 || slot >= silentSnapshot.size()) {
			return;
		}
		silentSnapshot.set(slot, stack);
		if ((slot == 12 || slot >= 30 && slot <= 32) && readyToParse(silentSnapshot)) {
			finishSilent();
		}
	}

	/** 结算：解析快照 + 回关闭包 + 清状态。 */
	private static void finishSilent() {
		int containerId = silentContainerId;
		List<ItemStack> snapshot = silentSnapshot;
		String title = silentTitle;
		silentCapture = false;
		silentContainerId = -1;
		silentSnapshot = null;
		silentCollectUntil = 0L;
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.getConnection() != null && containerId >= 0) {
			minecraft.getConnection().send(
				new net.minecraft.network.protocol.game.ServerboundContainerClosePacket(containerId));
		}
		if (discardSilentResult) return;
		int before = entries.size();
		try {
			if (snapshot != null) {
				parseSilentItems(snapshot, title);
			}
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] 静默采集解析失败", t);
		}
		if (entries.isEmpty() && before == 0) {
			OrQol.LOGGER.info("[ORQoL] 静默采集：结算后仍无条目（今天可能没有任务）");
		}
	}

	/**
	 * 玩家主动打开提交清单 HUD（默认 Z 键 / 设置界面开关）时拉一次。
	 *
	 * <p>清单为空或超过 10 分钟才真的请求，并且两次自动请求至少间隔 30 秒，
	 * 避免连按快捷键时刷屏。请求走 {@link #requestSilent()}，不弹任何界面。
	 */
	public static void requestIfStale() {
		long now = System.currentTimeMillis();
		boolean stale = entries.isEmpty() || now - lastUpdated > AUTO_REQUEST_STALE_MS;
		if (!stale) {
			return;
		}
		if (now - lastAutoRequest < AUTO_REQUEST_GAP_MS) {
			return;
		}
		if (!com.orqol.blocks.OrqolGate.isOriginRealms()) {
			return;
		}
		lastAutoRequest = now;
		requestSilent();
	}

	/** 超时清理：服务端没回容器内容（例如没有任务）时别一直卡在窗口里。 */
	private static void silentTimeout(long now) {
		if (silentCapture && now - silentSince > SILENT_TIMEOUT_MS) {
			finishSilent();
			OrQol.LOGGER.info("[ORQoL] 静默采集：超时未收到容器内容");
		}
	}

	private static void parseSilentItems(List<ItemStack> items, String title) {
		if (items == null || items.isEmpty()) {
			return;
		}
		// 完成状态下 12/13/14 是「任务完成！」，30/31/32 是「已送达！」。
		for (ItemStack stack : items) {
			if (stack == null || stack.isEmpty()) {
				continue;
			}
			String n = stack.getHoverName().getString();
			String r = rawName(stack);
			if (completedName(n) || completedName(r)) {
				if (!entries.isEmpty()) {
					OrQol.LOGGER.info("[ORQoL] 静默采集：今日任务已完成，清空提交清单");
					clear();
				}
				return;
			}
		}
		Minecraft minecraft = Minecraft.getInstance();
		net.minecraft.world.Container inventory = minecraft.player == null ? null : minecraft.player.getInventory();
		// 实测布局（6.3.8 槽位 dump，72 格菜单）：
		//   0 退出 · 8 了解更多关于连续记录 · 12/13/14 去找獾接受 · 16 当前连续记录积分
		//   25 即将获得的奖励 · 30/31/32 材料 · 34 距离连续登录重置还有天数
		//   36 之后是玩家背包
		// 材料**带 lore**，所以不能再“有 lore 就跳过”；改为：GUI 区里连续三格、且不是已知提示物。
		int limit = Math.min(items.size(), 36);
		List<Entry> run = new ArrayList<>();
		int runStart = -1;
		for (int i = hasMaterialRow(items) ? 30 : 0; i < limit; i++) {
			ItemStack stack = items.get(i);
			if (stack == null || stack.isEmpty()) {
				run.clear();
				runStart = -1;
				continue;
			}
			// 名称命中界面固定文案，或者 lore 是提示行（「Basic: (1/5)」「Time left: …」），都不算材料：
			// 静默路径原来只看名字，服务端/译名一换词就会把按钮当材料（12-02/03 出现过
			// 「去找獾接受x5」「退出/了解更多关于连击/即将获得的奖励」「已送达！」被当成清单）。
			if (isStreakChrome(stack.getHoverName().getString()) || isStreakChrome(rawName(stack))
					|| isHintLore(loreText(stack))) {
				run.clear();
				runStart = -1;
				continue;
			}
			if (run.isEmpty()) {
				runStart = i;
			}
			run.add(new Entry(stack.copy(), inventory == null ? 0 : countInInventory(inventory, stack),
				stack.getCount()));
			if (run.size() == 3) {
				break;
			}
		}
		// 三格必须**连续槽位**（30/31/32 这种），否则是散落的装饰物。
		if (run.size() < 3) {
			OrQol.LOGGER.info("[ORQoL] 静默采集：没找到 3 件材料（可能已交完或今天没任务）");
			return;
		}
		update(new ArrayList<>(run), title == null ? "" : title);
		OrQol.LOGGER.info("[ORQoL] 静默采集完成：{} 件（未弹界面，槽位 {} 起）", run.size(), runStart);
	}

	/** 连续任务界面里的固定提示/按钮文案：这类格子不可能是提交材料。
	 *
	 * <p>按最新译文基础（zh_overrides.json：Current Streak Score:/Streak Highscore:/Time Left:/
	 * Click to accept task/Go to Badger to deliver items/Delivered!）补齐：旧正则只认「去找獾」，
	 * 新译名「去找 Badger 交付物品」匹配不到；「剩余时间」「点击接受任务」「已送达！」同理。
	 * 英文兜底保留，防止客户端没来得及翻译时漏排除。 */
	private static final java.util.regex.Pattern STREAK_CHROME = java.util.regex.Pattern.compile(
		"^(退出|了解更多|去找|剩余时间|点击接受任务|当前连续记录|即将获得的奖励|距离连续登录重置|连续记录积分)"
			+ "|连续记录|连胜积分|Streak|Days Until|已送达|Delivered|Time Left|Click to accept|Go to Badger",
		java.util.regex.Pattern.CASE_INSENSITIVE);

	private static boolean isStreakChrome(String name) {
		return name != null && STREAK_CHROME.matcher(name).find();
	}

	/**
	 * 从 NPC 对话里采集：OR 的任务对话是 26.3 dialog，body 里可以带物品（ItemBody）。
	 *
	 * <p>两条路：
	 * <ol>
	 *   <li>对话正文里提到连胜/提交（或獾），且 body 里摆着 3 件以上物品 → 直接当提交材料；</li>
	 *   <li>提到了但没有物品（或物品不足 3 件）→ 自动发一次 {@code /streaks} 把真正的清单界面
	 *       调出来，由容器那条路径采集。同一时间最多 30 秒一次，且只在清单为空或超过 10 分钟
	 *       没更新时才发，避免刷命令。</li>
	 * </ol>
	 */
	private static void fromDialog(Minecraft minecraft,
			net.minecraft.client.gui.screens.dialog.DialogScreen<?> screen) {
		Object raw = readField(screen, "dialog");
		if (!(raw instanceof net.minecraft.server.dialog.Dialog dialog)) {
			return;
		}
		net.minecraft.server.dialog.CommonDialogData common = dialog.common();
		String title = common.title() == null ? "" : common.title().getString();
		StringBuilder text = new StringBuilder(title);
		List<ItemStack> items = new ArrayList<>();
		for (net.minecraft.server.dialog.body.DialogBody body : common.body()) {
			if (body instanceof net.minecraft.server.dialog.body.ItemBody item) {
				items.add(item.item().create());
			} else if (body instanceof net.minecraft.server.dialog.body.PlainMessage message) {
				if (message.contents() != null) {
					text.append('\n').append(message.contents().getString());
				}
			}
		}
		String joined = text.toString();
		String lower = joined.toLowerCase(Locale.ROOT);
		boolean streakTalk = lower.contains("streak") || joined.contains("连胜")
			|| lower.contains("badger") || joined.contains("獾") || joined.contains("提交");
		if (!streakTalk) {
			return;
		}
		if (items.size() >= 3) {
			List<Entry> found = new ArrayList<>();
			for (ItemStack stack : items.subList(0, Math.min(items.size(), MAX_ENTRIES))) {
				found.add(new Entry(stack.copy(),
					countInInventory(minecraft.player.getInventory(), stack), stack.getCount()));
			}
			update(found, title);
			return;
		}
		autoRequest(minecraft);
	}

	/** 清单为空或太旧时，自动请求一次清单界面（限流 30 秒一次）。 */
	private static void autoRequest(Minecraft minecraft) {
		if (refresh.pending || silentCapture) return;
		long now = System.currentTimeMillis();
		if (now - lastAutoRequest < AUTO_REQUEST_GAP_MS) {
			return;
		}
		boolean stale = entries.isEmpty() || now - lastUpdated > AUTO_REQUEST_STALE_MS;
		if (!stale) {
			return;
		}
		if (minecraft.getConnection() == null) {
			return;
		}
		lastAutoRequest = now;
		awaitingAutoClose = true;
		OrQol.LOGGER.info("[ORQoL] 自动请求 /streaks 静默采集");
		minecraft.getConnection().sendCommand("streaks");
	}


	private static Object readField(Object target, String name) {
		Class<?> type = target.getClass();
		while (type != null) {
			try {
				java.lang.reflect.Field field = type.getDeclaredField(name);
				field.setAccessible(true);
				return field.get(target);
			} catch (NoSuchFieldException ignored) {
				type = type.getSuperclass();
			} catch (Throwable ignored) {
				return null;
			}
		}
		return null;
	}


	/** 诊断：把最近一次识别结果和当前界面的每一件物品写进日志。 */
	/**
	 * 诊断：打印最近一次识别结果与最近一次容器快照。
	 *
	 * <p>不要读“当前界面”——客户端指令是在聊天界面关掉之后才执行的，那时 screen 已经不是容器了
	 * （0.5.9 的 dump 因此打印出标题空、条目 0）。容器快照是在界面开着的时候抓的。
	 */

	/**
	 * 当前打开的容器里是否摆着清单上的那几件材料（用来决定要不要在这块界面上画一份 HUD）。
	 *
	 * <p>原版在打开界面时会整个隐藏 HUD，所以只靠 HudElement 的话，玩家在 /streaks 界面里
	 * 是看不到清单的；这条判断让界面里也能叠一份。
	 */
	/**
	 * 背包里现有的同类物品数量：HUD 每帧现算，捡到材料数字会立刻跟着变。
	 *
	 * <p><b>绝不能只按物品 id 统计</b>：OriginRealms 的自定义物品大量是 Polymer 的
	 * {@code minecraft:paper} 底子（獾币、雕像、逆转之书、霜之碎片、蓝莓、棉莎草、蜗牛壳、
	 * 石灰岩……），只看 id 会把背包里所有 paper 物品累加到同一条需求上。实测
	 * 2026-12-13 06:53 的任务要求「霜之碎片x5」，背包里 0 个霜之碎片，但背包共有 78 个 paper
	 * 物品（4 座雕像 + 獾币 64+8 + 工具 + 逆转之书），旧实现会显示「霜之碎片 78/5」。
	 * 所以必须和采集时（{@link #countInInventory}）用同一套判定，见
	 * {@link #sameRequirement}（按 OR 物品身份：底子 + Polymer id + custom_model_data）。
	 */
	public static int currentHave(ItemStack sample) {
		if (sample == null) {
			return 0;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null) {
			return 0;
		}
		refreshHaveCache(minecraft);
		int total = 0;
		for (ItemStack stack : haveSnapshot) {
			if (sameRequirement(stack, sample)) {
				total += stack.getCount();
			}
		}
		return total;
	}

	/** 背包快照：按客户端 tick 缓存一份深拷贝，计数时逐格用 {@link #sameRequirement} 比对，
	 *  不做 id 级聚合（paper 底子的自定义物品不能互相顶替）。 */
	private static List<ItemStack> haveSnapshot = List.of();
	private static long haveCacheTick = Long.MIN_VALUE;

	private static void refreshHaveCache(Minecraft minecraft) {
		long tick = minecraft.level == null ? 0L : minecraft.level.getGameTime();
		if (tick == haveCacheTick) {
			return;
		}
		haveCacheTick = tick;
		List<ItemStack> snapshot = new ArrayList<>();
		if (minecraft.player != null) {
			for (ItemStack stack : minecraft.player.getInventory()) {
				if (stack != null && !stack.isEmpty()) {
					snapshot.add(stack.copy());
				}
			}
		}
		haveSnapshot = snapshot;
	}

	public static void clear() {
		if (entries.isEmpty()) return;
		entries = List.of();
		sourceTitle = "";
		lastUpdated = 0L;
		save();
	}
}
