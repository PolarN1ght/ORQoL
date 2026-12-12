package com.orqol.client;

import com.orqol.OrQol;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
	private static final Set<String> LOGGED_SCREENS = new LinkedHashSet<>();
	/** 识别失败时打过槽位名的屏幕标题（避免刷屏）。 */
	private static final Set<String> LOGGED_SCREEN_NAMES = new LinkedHashSet<>();

	private static volatile List<Entry> entries = List.of();
	private static volatile String sourceTitle = "";
	private static volatile long lastUpdated;
	/** 连续多少次扫描没找到材料（用来区分“服务端还没下发”与“真的没有”）。 */
	private static int emptyScans;
	private static long lastScan;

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
				array.add(o);
			}
			java.nio.file.Files.createDirectories(path.getParent());
			java.nio.file.Files.writeString(path, array.toString(),
				java.nio.charset.StandardCharsets.UTF_8);
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] 保存提交清单失败：{}", t.toString());
		}
	}

	/** 启动时恢复上次的清单，避免每次进游戏都要先开一次 /streaks。 */
	public static void load() {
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
				String savedName = o.has("name") ? o.get("name").getAsString() : "";
				String liveName = stack.getHoverName().getString();
				if (savedName.contains("任务完成") || liveName.contains("任务完成")
						|| savedName.contains("Task Complete") || savedName.contains("Completed")) {
					continue;
				}
				loaded.add(new Entry(stack, o.get("have").getAsInt(), o.get("need").getAsInt()));
			}
			if (!loaded.isEmpty()) {
				entries = loaded;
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

	public static void tick(Minecraft minecraft) {
		if (minecraft == null || minecraft.player == null) {
			return;
		}
		long now = System.currentTimeMillis();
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
		if (silentRetryAt > 0L && now >= silentRetryAt) {
			silentRetryAt = 0L;
			com.orqol.OrQol.LOGGER.info("[ORQoL] 静默采集：执行自动重试");
			requestSilent();
			silentRetryLeft = Math.max(0, silentRetryLeft - 1);
			silentRetryAt = 0L;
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
		try {
			Screen screen = current;
			// NPC 对话（26.3 dialog）里也可能直接摆着要提交的物品；先试这条路，省掉手动 /streaks。
			if (screen instanceof net.minecraft.client.gui.screens.dialog.DialogScreen<?> dialogScreen) {
				fromDialog(minecraft, dialogScreen);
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
				// 万一服务端换了标记文字，这里至少留下一条线索：大界面里出现 3 件以上
				// 「不是纸、没有 lore」的真实物品，很像提交清单却又不认识标记。
				if (menu.slots.size() >= 40
						&& collectRequirements(menu, inventory).size() >= 3) {
					logOnce("unmarked", title, List.of());
					logCandidateNames(menu, inventory, title);
				}
				return;
			}
			// 完成状态也要先走完自动关窗：原来这里直接 return，导致「交完之后自动弹出的
			// 窗口」永远不关。
			boolean completed = isCompletedScreen(menu, inventory);
			List<Entry> found = completed ? List.of() : collectRequirements(menu, inventory);
			captureSnapshot(minecraft, menu, inventory, title, found);
		save();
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
			OrQol.LOGGER.warn("[ORQoL] 读取提交清单失败", t);
		}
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
		StringBuilder detail = new StringBuilder();
		for (Entry entry : found) {
			detail.append(entry.stack().getHoverName().getString())
				.append('x').append(entry.need()).append(' ');
		}
		OrQol.LOGGER.info("[ORQoL] 提交清单更新：{} 项 需要={}（{}）",
			found.size(), detail.toString().trim(), title);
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
				|| !ItemStack.isSameItemSameComponents(a.stack(), b.stack())) {
				return false;
			}
		}
		return true;
	}

	/** 最近一次打开的容器界面快照：标题 + 每个槽位的名字/数量/lore，用来诊断识别不到的原因。 */
	private static volatile List<String> snapshot = List.of();
	private static volatile String snapshotTitle = "";
	private static volatile String snapshotKey = "";
	private static final java.util.Set<String> LOGGED_SNAPSHOTS = new java.util.LinkedHashSet<>();

	private static void captureSnapshot(Minecraft minecraft, AbstractContainerMenu menu,
			net.minecraft.world.Container inventory, String title, List<Entry> found) {
		StringBuilder key = new StringBuilder(title).append('|').append(menu.slots.size());
		for (int i = 0; i < menu.slots.size() && i < 12; i++) {
			Slot slot = menu.slots.get(i);
			if (slot != null) {
				key.append('|').append(slot.getItem().getHoverName().getString())
					.append('x').append(slot.getItem().getCount());
			}
		}
		String keyText = key.toString();
		if (keyText.equals(snapshotKey)) {
			return;
		}
		snapshotKey = keyText;
		snapshotTitle = title;
		List<String> lines = new ArrayList<>();
		for (int i = 0; i < menu.slots.size(); i++) {
			Slot slot = menu.slots.get(i);
			if (slot == null || slot.getItem().isEmpty()) {
				continue;
			}
			ItemStack stack = slot.getItem();
			String side = slot.container == inventory ? "player" : "box";
			StringBuilder lore = new StringBuilder();
			ItemLore itemLore = stack.get(DataComponents.LORE);
			if (itemLore != null) {
				for (Component line : itemLore.lines()) {
					if (line != null) {
						lore.append('|').append(line.getString());
					}
				}
			}
			lines.add(String.format("slot#%d %s %s x%d lore=%s", i, side,
				stack.getHoverName().getString(), stack.getCount(), lore));
		}
		snapshot = List.copyOf(lines);
		if (LOGGED_SNAPSHOTS.size() < 60 && LOGGED_SNAPSHOTS.add(keyText)) {
			OrQol.LOGGER.info("[ORQoL] 容器快照：标题=\"{}\" 槽位={} 命中={}", title,
				menu.slots.size(), found.size());
			for (String line : lines) {
				OrQol.LOGGER.info("[ORQoL]   {}", line);
			}
		}
	}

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

	/** 整屏是不是“今天已经全部交完”的状态。 */
	private static boolean isCompletedScreen(AbstractContainerMenu menu,
			net.minecraft.world.Container inventory) {
		for (Slot slot : menu.slots) {
			if (slot == null || slot.container == inventory || slot.getItem().isEmpty()) {
				continue;
			}
			String name = slot.getItem().getHoverName().getString();
			if (name.contains("任务完成") || name.contains("Task Complete")
				|| name.contains("Completed")) {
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
			if (!stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, sample)) {
				total += stack.getCount();
			}
		}
		return total;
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
	private static final java.util.Set<String> LOGGED_DIALOGS = new java.util.LinkedHashSet<>();

	// ---- 静默采集：在数据包层截取，完全不弹界面 --------------------------------

	/** 静默请求窗口：窗口内到达的容器包在 {@code ClientPacketListenerMixin} 里直接拦下。 */
	private static volatile boolean silentCapture;
	/** 静默采集首包为空时的自动重试（最多 2 次，间隔 2 秒）。 */
	private static int silentRetryLeft = 2;
	private static long silentRetryAt;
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
		if (minecraft.getConnection() == null || minecraft.player == null) {
			return;
		}
		silentCapture = true;
		silentContainerId = -1;
		silentRetryLeft = 2;
		silentRetryAt = 0L;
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

	/** 打开界面包：窗口内直接取消，返回 true 表示已拦截（不会生成界面）。 */
	public static boolean onSilentOpenScreen(int containerId, Component title) {
		if (!silentCapture) {
			return false;
		}
		silentContainerId = containerId;
		silentTitle = title == null ? "" : title.getString();
		OrQol.LOGGER.info("[ORQoL] 静默采集：拦下界面 id={} 标题=\"{}\"", containerId, silentTitle);
		return true;
	}

	public static boolean isSilentContainer(int containerId) {
		return silentCapture && containerId == silentContainerId;
	}

	/**
	 * 容器内容包：**先不关闭**，把快照收下来。
	 *
	 * <p>服务端发来的第一个内容包经常是空的（物品随后才到），之前的写法一收到就回关闭包，
	 * 服务端就不再补发，于是 HUD 永远是空的——只有玩家自己打开界面才看得到数据。
	 * 现在改为：取消这个包（界面不生成），把快照存起来；如果已经有物品就立刻结算，
	 * 否则等 1.2 秒内后续的 {@code ContainerSetSlot} 补齐再结算，最后才回关闭包。
	 */
	public static boolean onSilentContainerContent(int containerId, List<ItemStack> items) {
		if (!isSilentContainer(containerId)) {
			return false;
		}
		silentSnapshot = new java.util.ArrayList<>(items == null ? List.of() : items);
		boolean hasItems = false;
		for (ItemStack stack : silentSnapshot) {
			if (stack != null && !stack.isEmpty()) {
				hasItems = true;
				break;
			}
		}
		if (hasItems) {
			OrQol.LOGGER.info("[ORQoL] 静默采集：内容包已带物品，立即结算");
			finishSilent();
		} else {
			silentCollectUntil = System.currentTimeMillis() + SILENT_COLLECT_MS;
			OrQol.LOGGER.info("[ORQoL] 静默采集：首包为空，等待 {} ms 内的补发内容", SILENT_COLLECT_MS);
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
		if (stack != null && !stack.isEmpty()) {
			// 拿到第一件真实物品后稍微再等一会（同批还有别的槽位），但不超过收集窗口。
			silentCollectUntil = Math.min(silentCollectUntil == 0L
				? System.currentTimeMillis() + 300L
				: System.currentTimeMillis() + 300L, System.currentTimeMillis() + 300L);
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
			silentCapture = false;
			silentContainerId = -1;
			OrQol.LOGGER.info("[ORQoL] 静默采集：超时未收到容器内容");
		}
	}

	private static void parseSilentItems(List<ItemStack> items, String title) {
		if (items == null || items.isEmpty()) {
			return;
		}
		boolean marked = false;
		for (ItemStack stack : items) {
			if (stack == null || stack.isEmpty()) {
				continue;
			}
			if (STREAK_MARKER.matcher(stack.getHoverName().getString()).find()
					|| STREAK_MARKER.matcher(rawName(stack)).find()) {
				marked = true;
				break;
			}
		}
		// 这里不再强制要求“连续任务标记”物品：静默请求是我们主动发的 /streaks，
		// 服务端下发的材料包里通常没有那件标记物品，旧检查会把整包判为无关（HUD 因此为空）。
		// 标记仍只作为日志信息，方便区分“打开了别的箱子”。
		if (!marked) {
			OrQol.LOGGER.info("[ORQoL] 静默采集：快照里没有标记物品，按主动 /streaks 请求继续解析");
		}
		// 诊断：打印快照前几格，解析失败时能直接看出服务端到底发了什么。
		try {
			StringBuilder dump = new StringBuilder();
			int shown = 0;
			for (ItemStack stack : items) {
				if (shown >= 6) {
					break;
				}
				if (stack == null || stack.isEmpty()) {
					continue;
				}
				if (dump.length() > 0) {
					dump.append("、");
				}
				dump.append(stack.getHoverName().getString()).append("x").append(stack.getCount());
				shown++;
			}
			OrQol.LOGGER.info("[ORQoL] 静默采集：快照 {} 格，前几项：{}", items.size(), dump);
		} catch (Throwable ignored) {
		}
		// 完成状态下 30/31/32 三格会变成「任务完成！」占位纸片：这不是材料，直接清空 HUD。
		for (ItemStack stack : items) {
			if (stack == null || stack.isEmpty()) {
				continue;
			}
			String n = stack.getHoverName().getString();
			String r = rawName(stack);
			if (n.contains("任务完成") || r.contains("Task Complete") || n.contains("Task Complete")
					|| n.contains("Completed") || r.contains("Completed")) {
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
		for (int i = 0; i < limit; i++) {
			ItemStack stack = items.get(i);
			if (stack == null || stack.isEmpty() || isStreakChrome(stack.getHoverName().getString())) {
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
		save();
		OrQol.LOGGER.info("[ORQoL] 静默采集完成：{} 件（未弹界面，槽位 {} 起）", run.size(), runStart);
	}

	/** 连续任务界面里的固定提示/按钮文案：这类格子不可能是提交材料。 */
	private static final java.util.regex.Pattern STREAK_CHROME = java.util.regex.Pattern.compile(
		"^(退出|了解更多|去找獾|当前连续记录|即将获得的奖励|距离连续登录重置|连续记录积分)"
			+ "|连续记录|连胜积分|Streak|Days Until",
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
		snapshotDialog(title, joined, items, streakTalk);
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

	private static void snapshotDialog(String title, String text, List<ItemStack> items, boolean streakTalk) {
		String key = title + "|" + items.size() + "|" + text.length();
		if (LOGGED_DIALOGS.size() > 40 || !LOGGED_DIALOGS.add(key)) {
			return;
		}
		StringBuilder names = new StringBuilder();
		for (ItemStack stack : items) {
			names.append(stack.getHoverName().getString()).append('x').append(stack.getCount())
				.append(' ');
		}
		OrQol.LOGGER.info("[ORQoL] 对话快照：标题=\"{}\" 相关={} 物品={} 正文={}",
			title, streakTalk, names.toString().trim(), text.length() > 160
				? text.substring(0, 160) : text);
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

	private static void logOnce(String key, String title, List<Entry> found) {
		String signature = key + "|" + title;
		if (LOGGED_SCREENS.size() > 32 || !LOGGED_SCREENS.add(signature)) {
			return;
		}
		OrQol.LOGGER.info("[ORQoL] 提交界面识别：标题=\"{}\" 识别条目={}（key={}）", title, found.size(), key);
	}

	/**
	 * 识别失败时把槽位名字的**原文**打一行出来（每屏最多一次、最多 12 个），
	 * 下次服务端再改标记文字时不用再猜。
	 */
	private static void logCandidateNames(AbstractContainerMenu menu, net.minecraft.world.Container inventory,
			String title) {
		if (LOGGED_SCREEN_NAMES.size() >= 8 || !LOGGED_SCREEN_NAMES.add(title == null ? "" : title)) {
			return;
		}
		StringBuilder out = new StringBuilder();
		int shown = 0;
		for (Slot slot : menu.slots) {
			if (shown >= 12) {
				break;
			}
			if (slot == null || slot.container == inventory || slot.getItem().isEmpty()) {
				continue;
			}
			out.append('|').append(rawName(slot.getItem()));
			shown++;
		}
		OrQol.LOGGER.info("[ORQoL] 提交界面候选槽位名：{}", out);
	}

	/** 诊断：把最近一次识别结果和当前界面的每一件物品写进日志。 */
	/**
	 * 诊断：打印最近一次识别结果与最近一次容器快照。
	 *
	 * <p>不要读“当前界面”——客户端指令是在聊天界面关掉之后才执行的，那时 screen 已经不是容器了
	 * （0.5.9 的 dump 因此打印出标题空、条目 0）。容器快照是在界面开着的时候抓的。
	 */
	public static void dump(Minecraft minecraft) {
		OrQol.LOGGER.info("[ORQoL] 提交清单 dump：标题=\"{}\" 条目={}", sourceTitle, entries.size());
		for (Entry entry : entries) {
			OrQol.LOGGER.info("[ORQoL]   {} {}/{}", entry.stack().getHoverName().getString(),
				entry.have(), entry.need());
		}
		OrQol.LOGGER.info("[ORQoL] 最近一次容器快照：标题=\"{}\" 行={}", snapshotTitle, snapshot.size());
		for (String line : snapshot) {
			OrQol.LOGGER.info("[ORQoL]   {}", line);
		}
	}

	/**
	 * 当前打开的容器里是否摆着清单上的那几件材料（用来决定要不要在这块界面上画一份 HUD）。
	 *
	 * <p>原版在打开界面时会整个隐藏 HUD，所以只靠 HudElement 的话，玩家在 /streaks 界面里
	 * 是看不到清单的；这条判断让界面里也能叠一份。
	 */
	/** 背包里现有的同类物品数量：HUD 每帧现算，捡到材料数字会立刻跟着变。 */
	public static int currentHave(ItemStack sample) {
		if (sample == null) {
			return 0;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null) {
			return 0;
		}
		// HUD 每帧都会问一次「背包里有多少」：按客户端 tick 缓存，避免每帧数一遍 36 格。
		refreshHaveCache(minecraft);
		String key = net.minecraft.core.registries.BuiltInRegistries.ITEM
			.getKey(sample.getItem()).toString();
		Integer cached = haveCache.get(key);
		return cached == null ? 0 : cached;
	}

	private static final java.util.Map<String, Integer> haveCache = new java.util.HashMap<>();
	private static long haveCacheTick = Long.MIN_VALUE;

	private static void refreshHaveCache(Minecraft minecraft) {
		long tick = minecraft.level == null ? 0L : minecraft.level.getGameTime();
		if (tick == haveCacheTick) {
			return;
		}
		haveCacheTick = tick;
		haveCache.clear();
		if (minecraft.player == null) {
			return;
		}
		for (ItemStack stack : minecraft.player.getInventory()) {
			if (stack == null || stack.isEmpty()) {
				continue;
			}
			String key = net.minecraft.core.registries.BuiltInRegistries.ITEM
				.getKey(stack.getItem()).toString();
			haveCache.merge(key, stack.getCount(), Integer::sum);
		}
	}

	public static void clear() {
		entries = List.of();
		sourceTitle = "";
	}
}
