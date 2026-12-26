package com.orqol.crafting;

import com.mojang.blaze3d.platform.InputConstants;
import com.orqol.BuildInfo;
import com.orqol.OrQol;
import com.orqol.blocks.OrqolGate;
import com.orqol.client.AuctionQuickList;
import com.orqol.client.StreakTasks;
import com.orqol.config.OrqolConfig;
import com.orqol.gui.RequestConfirmScreen;
import com.orqol.mixin.RecipeSlotAccessor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;

import java.util.function.Predicate;

import static com.orqol.crafting.CatalogRules.*;

/** One client-thread transaction at a time. Only verified server UI slots receive clicks. */
public final class RecipeLookup {
	// Key ownership is fixed at launch, independent of REI's asynchronous registry reloads.
	public static final boolean BROWSER_KEYS = browserHandlesKeys(FabricLoader.getInstance()::isModLoaded);
	private static final boolean TRACE = BuildInfo.probe();
	private static final long TIMEOUT = 4_000_000_000L;
	private static final Component CANCEL_HINT = Component.literal("  Esc 取消").withColor(0xC5CAD1);
	private static final Component RECIPE_PROGRESS = Component.literal("正在查询配方…").append(CANCEL_HINT);
	private static final Component USES_PROGRESS = Component.literal("正在查询用途…").append(CANCEL_HINT);
	private static Request pending;
	private static long nextPress, noticeUntil;
	private static String notice;
	private RecipeLookup() {}

	static boolean browserHandlesKeys(Predicate<String> loaded) {
		return loaded.test("roughlyenoughitems") || loaded.test("jei");
	}

	/** The optional REI index updates independently of its native keyboard handler. */
	public interface Browser {
		void update(Minecraft mc);
	}
	private static volatile Browser browser;

	public static void attach(Browser client) {
		browser = client;
	}

	private static final class Request {
		final Identity target;
		final Action action;
		final String query;
		Screen source;
		Screen observed;
		boolean awaitingRecipe;
		int filters, stableTicks;
		int state = -1;
		long deadline;

		Request(Identity target, Action action, String query, Screen source, boolean direct) {
			this.target = target;
			this.action = action;
			this.query = query;
			awaitNext(source, direct);
		}

		void awaitNext(Screen from, boolean finalPage) {
			source = from;
			observed = null;
			awaitingRecipe = finalPage;
			state = -1;
			stableTicks = 0;
			deadline = System.nanoTime() + TIMEOUT;
		}
	}

	public static void register() {
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((mc, level) -> reset());
		ClientPlayConnectionEvents.DISCONNECT.register((listener, mc) -> reset());
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			Browser current = browser;
			if (current != null) {
				try { current.update(mc); }
				catch (RuntimeException | LinkageError ex) {
					if (browser == current) browser = null;
					OrQol.LOGGER.warn("[ORQoL] REI integration unavailable until reload", ex);
				}
			}
			if (pending == null) return;
			try { tick(mc, pending); } catch (RuntimeException ex) { failed(ex); }
		});
		net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents.MODIFY_COMMAND.register(
			CatalogSearch::translateCommand);
	}

	public static void reload(ResourceManager manager) {
		RecipeCatalog.reload(manager);
		CatalogSearch.reset();
	}

	private static void reset() {
		pending = null;
		notice = null;
		nextPress = 0;
	}

	private static void stop(String message) {
		if (TRACE && pending != null) OrQol.LOGGER.info("[ORQoL][recipe] {} {}: {}",
			pending.action, pending.target.id(), message == null ? "done" : message);
		pending = null;
		notice = message;
		noticeUntil = System.nanoTime() + 2_500_000_000L;
	}

	private static void failed(RuntimeException ex) {
		stop("配方查询已停止");
		OrQol.LOGGER.warn("[ORQoL] Stopped recipe lookup", ex);
	}

	private static boolean enabled(Minecraft mc) {
		return mc.player != null && mc.getConnection() != null && mc.gameMode != null
			&& !mc.player.isSpectator() && OrqolConfig.get().recipeLookup && !OrqolConfig.get().safeMode
			&& OrqolGate.isOriginRealms() && !RequestConfirmScreen.active()
			&& !StreakTasks.silentActive() && !AuctionQuickList.isBusy();
	}

	public static boolean key(long window, int action, KeyEvent event) {
		if (action == InputConstants.RELEASE) return false;
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.gui == null || mc.getWindow() == null || window != mc.getWindow().handle()) return false;
		var screen = mc.gui.screen();
		if (pending != null && (event.isEscape() || mc.options.keyInventory.matches(event))) {
			stop("已取消查询");
			return false;
		}
		if (!(screen instanceof AbstractContainerScreen<?> container)) return false;
		if (pending != null && hidden(container)) return true;
		// Let the browser handle its own focus, key bindings and empty results, even
		// over catalogue slots. Only an explicit catalogue button starts a server request.
		if (BROWSER_KEYS) return false;
		var cfg = OrqolConfig.get();
		Action mode = event.key() == cfg.recipeKey ? Action.RECIPE : event.key() == cfg.usesKey ? Action.USES : null;
		if (mode == null || event.hasShiftDown() || event.hasControlDown() || event.hasAltDown()
				|| event.key() < InputConstants.KEY_A || event.key() > InputConstants.KEY_Z
				|| screen.isInputCaptured() || screen.getFocused() instanceof net.minecraft.client.gui.components.EditBox
				|| reserved(mc, event)) return false;
		if (!enabled(mc)) return false;
		if (pending != null || action != InputConstants.PRESS || System.nanoTime() < nextPress) return true;
		if (container.getMenu() != mc.player.containerMenu || !container.getMenu().getCarried().isEmpty()
				|| container.isDragging() || mc.mouseHandler.isLeftPressed() || mc.mouseHandler.isRightPressed()) return false;
		try {
			var slot = ((RecipeSlotAccessor) container).orqol$slotAt(
				mc.mouseHandler.getScaledXPos(mc.getWindow()), mc.mouseHandler.getScaledYPos(mc.getWindow()));
			if (slot == null || !slot.isActive() || !slot.hasItem()) return false;
			nextPress = System.nanoTime() + 400_000_000L;
			notice = null;
			start(mc, container, slot, mode);
		} catch (RuntimeException ex) { failed(ex); }
		return true;
	}

	public static boolean reserved(Minecraft mc, KeyEvent event) {
		if (mc.options.keyInventory.matches(event) || mc.options.keyDrop.matches(event)
				|| mc.options.keySwapOffhand.matches(event)) return true;
		for (var mapping : mc.options.keyHotbarSlots) if (mapping.matches(event)) return true;
		return false;
	}

	private static void start(Minecraft mc, AbstractContainerScreen<?> screen, Slot slot, Action mode) {
		ItemStack stack = slot.getItem();
		Identity id = RecipeCatalog.identity(stack);
		Page page = RecipeCatalog.page(screen.getTitle());
		if (page != Page.OTHER && screen.getMenu() instanceof ChestMenu chest
				&& chest.getRowCount() == 6 && slot.index < 54) {
			if (!resultSlot(page, slot.index)) return;
			if (!RecipeCatalog.result(slot.index, stack).supports(mode)) {
				stop(unavailable(mode));
				return;
			}
			pending = new Request(id, mode, "", screen, true);
			click(mc, screen, slot.index, mode.button);
			return;
		}

		// Server menu icons often masquerade as items. The actual inventory section is
		// still queryable while a menu is open. Never search for their vanilla carrier.
		if (slot.container != mc.player.getInventory() && screen.getMenu() instanceof ChestMenu
				&& RecipeCatalog.serverMenu(screen.getTitle())) return;
		if (id.id().startsWith("minecraft:") && stack.has(net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA)) {
			stop("此模型没有可核实的图鉴物品 ID");
			return;
		}
		var inventory = mc.player.getInventory();
		boolean hand = mode == Action.RECIPE && slot.container == inventory
			&& slot.getContainerSlot() == inventory.getSelectedSlot()
			&& mc.getConnection().getCommands().getRoot().getChild("recipe") != null;
		send(mc, screen, stack, id, mode, hand);
	}

	/** An explicit button in REI. Never issue a command while indexing or building a view. */
	public static void fromBrowser(ItemStack stack, boolean uses, AbstractContainerScreen<?> previous) {
		Minecraft mc = Minecraft.getInstance();
		if (previous == null || !enabled(mc) || pending != null || previous.getMenu() != mc.player.containerMenu
				|| !previous.getMenu().getCarried().isEmpty() || stack.isEmpty()) return;
		Identity id = RecipeCatalog.identity(stack);
		if (!id.id().startsWith("originrealms:")) return;
		mc.setScreenAndShow(previous);
		if (mc.gui.screen() == previous && previous.getMenu() == mc.player.containerMenu)
			send(mc, previous, stack, id, uses ? Action.USES : Action.RECIPE, false);
	}

	private static void send(Minecraft mc, AbstractContainerScreen<?> screen, ItemStack stack,
			Identity id, Action mode, boolean hand) {
		var root = mc.getConnection().getCommands().getRoot();
		String query = hand ? "" : RecipeCatalog.query(stack, id);
		if (!hand && (query.isEmpty() || root.getChild("catalog") == null
				|| root.getChild("catalog").getChild("search") == null)) {
			stop("未找到可用的图鉴搜索名称或指令");
			return;
		}
		pending = new Request(id, mode, query, screen, hand);
		if (TRACE) OrQol.LOGGER.info("[ORQoL][recipe] {} {} via {}", mode, id.id(), hand ? "recipe" : "catalog");
		mc.getConnection().sendCommand(hand ? "recipe" : "catalog search " + query);
	}

	private static String unavailable(Action mode) {
		return mode == Action.RECIPE ? "此物品未提供配方入口" : "此物品未提供用途入口";
	}

	private static void tick(Minecraft mc, Request request) {
		if (!enabled(mc)) { reset(); return; }
		if (System.nanoTime() > request.deadline) { stop("服务器没有返回对应页面，查询已停止"); return; }
		Screen now = mc.gui.screen();
		if (now == request.source || now == null) return;
		if (!(now instanceof AbstractContainerScreen<?> screen) || !(screen.getMenu() instanceof ChestMenu menu)
				|| menu.getRowCount() != 6 || menu != mc.player.containerMenu) {
			stop("界面已切换，查询已停止");
			return;
		}
		if (request.observed != null && request.observed != screen) {
			stop("图鉴已切换，查询已停止");
			return;
		}
		if (request.observed != screen) {
			Page page = RecipeCatalog.page(screen.getTitle());
			if (request.awaitingRecipe) {
				stop(page == Page.RECIPES ? null : "服务器没有打开配方页");
				return;
			}
			if (page != Page.ITEMS || !matchesTitle(screen.getTitle().getString(), request.query)) {
				stop("搜索页面不匹配，已停止");
				return;
			}
			request.observed = screen;
		}
		if (!menu.getCarried().isEmpty() || screen.isDragging()) { stop("请先放下鼠标上的物品"); return; }
		if (menu.getStateId() != request.state) {
			request.state = menu.getStateId();
			request.stableTicks = 0;
		}
		if (++request.stableTicks < 3 || menu.getSlot(FILTER_SLOT).getItem().isEmpty()) return;
		int slot = RecipeCatalog.select(menu, request.target, request.action);
		if (slot >= 0) {
			request.awaitNext(screen, true);
			click(mc, screen, slot, request.action.button);
			return;
		}
		if (request.stableTicks < 10) return;
		if (slot == AMBIGUOUS) { stop("匹配到多个物品，请手动选择"); return; }
		if (slot == UNSUPPORTED) { stop(unavailable(request.action)); return; }
		// The server persists its filter. Change it only after a miss on a restricted search.
		if (restricted(screen.getTitle().getString()) && request.filters < 2
				&& RecipeCatalog.filterButton(menu.getSlot(FILTER_SLOT).getItem())) {
			request.filters++;
			request.awaitNext(screen, false);
			click(mc, screen, FILTER_SLOT, 1);
			return;
		}
		stop("当前图鉴页没有精确匹配，请检查筛选条件");
	}

	private static void click(Minecraft mc, AbstractContainerScreen<?> screen, int index, int button) {
		if (pending == null || mc.gui.screen() != screen || !(screen.getMenu() instanceof ChestMenu menu)
				|| menu != mc.player.containerMenu || menu.getRowCount() != 6 || !menu.getCarried().isEmpty()
				|| mc.mouseHandler.isLeftPressed() || mc.mouseHandler.isRightPressed()) {
			stop("菜单已变动，查询已停止");
			return;
		}
		Page page = RecipeCatalog.page(screen.getTitle());
		if (!pending.query.isEmpty() && (page != Page.ITEMS || !matchesTitle(screen.getTitle().getString(), pending.query))) {
			stop("搜索页面已变化");
			return;
		}
		if (index == FILTER_SLOT) {
			if (page != Page.ITEMS || pending.query.isEmpty() || !matchesTitle(screen.getTitle().getString(), pending.query)
					|| !RecipeCatalog.filterButton(menu.getSlot(index).getItem())) { stop("筛选按钮不匹配"); return; }
		} else {
			if (!resultSlot(page, index)) { stop("槽位不匹配"); return; }
			var hit = RecipeCatalog.result(index, menu.getSlot(index).getItem());
			if (!pending.target.matches(hit.identity()) || !hit.supports(pending.action)) {
				stop("物品已变动，查询已停止");
				return;
			}
		}
		if (TRACE) OrQol.LOGGER.info("[ORQoL][recipe] menu={} slot={} button={}", menu.containerId, index, button);
		mc.gameMode.handleContainerInput(menu.containerId, index, button, ContainerInput.PICKUP, mc.player);
	}

	private static boolean hidden(AbstractContainerScreen<?> screen) {
		Request r = pending;
		if (r == null || r.query.isEmpty()) return false;
		if (screen == r.observed) return true;
		if (screen == r.source && !r.awaitingRecipe && r.filters == 0) return false;
		return screen.getMenu() instanceof ChestMenu menu
			&& intermediatePage(menu.getRowCount(), screen.getTitle(), r.query);
	}

	static boolean intermediatePage(int rows, Component title, String query) {
		return rows == 6 && RecipeCatalog.page(title) == Page.ITEMS && matchesTitle(title.getString(), query);
	}

	public static boolean mousePress(Minecraft mc) {
		if (pending == null || mc.gui == null) return false;
		if (mc.gui.screen() instanceof AbstractContainerScreen<?> screen && hidden(screen)) return true;
		stop("已取消查询");
		return false;
	}

	static Component progressText(Action action) {
		return action == Action.RECIPE ? RECIPE_PROGRESS : USES_PROGRESS;
	}

	public static boolean renderProgress(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics) {
		if (!hidden(screen)) return false;
		var font = Minecraft.getInstance().font;
		graphics.nextStratum();
		graphics.centeredText(font, progressText(pending.action), screen.width / 2,
			(screen.height - font.lineHeight) / 2, 0xffffffff);
		return true;
	}

	public static void feedback(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics) {
		if (notice == null) return;
		if (System.nanoTime() > noticeUntil) {
			notice = null;
			return;
		}
		graphics.nextStratum();
		var font = Minecraft.getInstance().font;
		int x = screen.width / 2, w = font.width(notice) / 2 + 6;
		graphics.fill(x - w, 4, x + w, 20, 0xdf13151a);
		graphics.centeredText(font, notice, x, 8, 0xffffcf80);
	}
}
