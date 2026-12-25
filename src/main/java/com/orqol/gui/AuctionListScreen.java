package com.orqol.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import com.orqol.OrQol;
import com.orqol.client.AuctionQuickList;
import com.orqol.client.InventorySnapshot;
import com.orqol.gui.DialogLayout.Box;
import com.orqol.lang.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** 背包入口直接读玩家的 36 格，拍卖行入口只能读真背包快照。两者都在确认时才换手。 */
public final class AuctionListScreen extends Screen {
	private static final Identifier INVENTORY_TEXTURE =
		Identifier.fromNamespaceAndPath("minecraft", "textures/gui/container/inventory.png");
	private static final Identifier CONFIRM =
		Identifier.fromNamespaceAndPath("minecraft", "textures/custom_ui/trading/trading_confirm.png");
	private static final Identifier CHECK = OrQol.id("textures/gui/sprites/confirm_tick.png");
	private static final Identifier RUBY_TEXTURE = OrQol.id("auction_ruby");
	private static final Identifier RUBY_SOURCE =
		Identifier.fromNamespaceAndPath("minecraft", "textures/custom_ui/ruby_icon.png");

	private static boolean rubyTried;
	private static boolean rubyLoaded;
	private final AbstractContainerScreen<?> parent;
	private final ListingSelection selection = new ListingSelection(this::itemAt);
	private final ListingPrice price = selection.price;
	private DialogLayout.Auction layout;
	private boolean hasConfirm;
	private boolean closeHandled;
	private boolean allowReplace;
	private String hint = "";
	private long hintUntil;

	public AuctionListScreen(AbstractContainerScreen<?> parent) {
		super(Component.literal(MenuText.tr("快速上架")));
		this.parent = parent;
	}

	Screen parent() { return parent; }
	public boolean fromInventory() { return parent instanceof InventoryScreen; }

	public ItemStack itemAt(int index) {
		if (index < 0 || index >= 36) return ItemStack.EMPTY;
		if (!fromInventory()) return InventorySnapshot.get(index);
		// 背包入口绝不回退到某次打开服务器菜单前的记录。
		if (!InventorySnapshot.live(minecraft) || parent.getMenu() != minecraft.player.inventoryMenu) {
			return ItemStack.EMPTY;
		}
		return minecraft.player.getInventory().getItem(index);
	}

	private static AuctionListScreen current() {
		Minecraft mc = Minecraft.getInstance();
		return mc != null && mc.gui != null && mc.gui.screen() instanceof AuctionListScreen screen ? screen : null;
	}

	public static boolean isVisible() { return current() != null; }

	/** 只有从「+」进入时才需要挡住服务端逐层重开的拍卖菜单。 */
	public static boolean blocksContainerScreens() {
		AuctionListScreen screen = current();
		return screen != null && !screen.fromInventory() && !screen.allowReplace;
	}

	public static void allowReplaceNext() {
		AuctionListScreen screen = current();
		if (screen != null) screen.allowReplace = true;
	}

	public static void setStatus(String text) {
		AuctionListScreen screen = current();
		if (screen != null) screen.showHint(text);
	}

	@Override
	protected void init() {
		layout = DialogLayout.auction(width, height);
		hasConfirm = minecraft.getResourceManager().getResource(CONFIRM).isPresent();
		closeHandled = false;
	}

	@Override
	public boolean isPauseScreen() { return false; }

	@Override
	public void tick() {
		if (fromInventory() && !AuctionQuickList.listingInProgress() && !allowReplace) refreshSelection();
	}

	private boolean refreshSelection() {
		switch (selection.refresh()) {
			case NONE -> { return true; }
			case COUNT -> showHint("数量已变，请重新定价");
			case REPLACED -> showHint("物品已变化，请重选");
		}
		return false;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		parent.extractBackground(g, -1, -1, partialTick);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		if (minecraft.player == null) return;
		// 背包本身与浮层一样大，避免再画一套物品、配方书和导航条。
		if (!fromInventory()) parent.extractRenderState(g, -1, -1, partialTick);
		boolean busy = AuctionQuickList.listingInProgress();
		boolean ready = !busy && !allowReplace && selection.ready();
		boolean warning = !hint.isEmpty() && System.currentTimeMillis() < hintUntil;
		g.nextStratum();
		g.fill(0, 0, width, height, 0x99000000);
		Box panel = layout.panel();
		String title = allowReplace ? "正在返回拍卖行…" : busy ? "上架中…" : "快速上架";
		DialogUi.panel(g, font, panel, warning ? "" : title, false);
		if (warning) DialogUi.label(g, font, panel.at(29, 0, 118, 24), hint, 0xFFFFB6AE, true);
		DialogUi.icon(g, panel, NavigatorButtons.Slot.AUCTION);
		if (!busy) DialogUi.close(g, layout.close(), layout.close().contains(mouseX, mouseY));
		drawSelection(g, mouseX, mouseY);
		drawPrice(g, busy || allowReplace);
		drawConfirm(g, ready, mouseX, mouseY);

		Box inv = layout.inventory();
		// 只取原版三排物品格和快捷栏，保留四像素面板底色作为分隔。
		g.blit(RenderPipelines.GUI_TEXTURED, INVENTORY_TEXTURE, inv.x(), inv.y(), 7, 83, 162, 54, 256, 256);
		g.blit(RenderPipelines.GUI_TEXTURED, INVENTORY_TEXTURE, inv.x(), inv.y() + 58, 7, 141, 162, 18, 256, 256);
		int hover = layout.indexAt(mouseX, mouseY);
		ItemStack selected = selection.selected(), carried = selection.carried();
		ItemStack tooltip = layout.listingRow().contains(mouseX, mouseY) ? selected : ItemStack.EMPTY;
		g.nextStratum();
		if (!selected.isEmpty()) {
			Box item = layout.item().inset(4);
			g.item(selected, item.x(), item.y());
			g.itemDecorations(font, selected, item.x(), item.y(), ""); // 数量在名称右侧显示一次
		}
		for (int index = 0; index < 36; index++) {
			Box b = layout.slot(index);
			if (index == selection.selectedFrom() || index == selection.carriedFrom()) {
				g.outline(b.x(), b.y(), b.w(), b.h(), index == selection.selectedFrom() ? 0xFF448039 : DialogUi.WHITE);
				continue;
			}
			ItemStack stack = itemAt(index);
			if (!stack.isEmpty()) drawStack(g, stack, b.inset(1));
			if (index == hover && !busy) {
				DialogUi.fill(g, b.inset(1), 0x60FFFFFF);
				tooltip = stack;
			}
		}
		if (!carried.isEmpty()) {
			g.nextStratum();
			drawStack(g, carried, new Box(mouseX - 8, mouseY - 8, 16, 16));
		} else if (!tooltip.isEmpty()) {
			g.setTooltipForNextFrame(font, tooltip, mouseX, mouseY);
		} else if (layout.confirm().contains(mouseX, mouseY) && ready) {
			g.setTooltipForNextFrame(font, BeyondNativeText.label("回车确认上架"), mouseX, mouseY);
		}
	}

	private void drawStack(GuiGraphicsExtractor g, ItemStack stack, Box box) {
		g.item(stack, box.x(), box.y());
		g.itemDecorations(font, stack, box.x(), box.y());
	}

	private void drawSelection(GuiGraphicsExtractor g, int mx, int my) {
		Box b = layout.item();
		ItemStack stack = selection.selected();
		boolean placing = !selection.carried().isEmpty();
		DialogUi.fill(g, b, DialogUi.BLACK);
		DialogUi.fill(g, b.inset(1), placing || !stack.isEmpty() ? 0xFFABE061 : 0xFF636363);
		DialogUi.fill(g, b.inset(2), 0xFF8B8B8B);
		if (b.contains(mx, my)) g.requestCursor(CursorTypes.POINTING_HAND);
		if (stack.isEmpty()) DialogUi.label(g, font, b, "+", DialogUi.WHITE, true);
		Box name = layout.name();
		if (placing || stack.isEmpty()) {
			DialogUi.label(g, font, name.at(0, 0, layout.quantity().right() - name.x(), name.h()),
				placing ? "点击左格放入物品" : "Shift + 左键选物品", DialogUi.MUTED, false);
			return;
		}
		String text = stack.getHoverName().getString();
		if (font.width(text) > name.w()) {
			text = font.plainSubstrByWidth(text, name.w() - font.width("…")) + "…";
		}
		DialogUi.label(g, font, name, Lang.cjkComponent(text, net.minecraft.network.chat.Style.EMPTY), DialogUi.INK, false);
		DialogUi.label(g, font, layout.quantity(), "×" + stack.getCount(), 0xFF245C27, true);
	}

	private void drawPrice(GuiGraphicsExtractor g, boolean busy) {
		Box b = layout.price();
		DialogUi.fill(g, b, DialogUi.BLACK);
		DialogUi.fill(g, b.inset(1), 0xFF373737);
		if (loadRuby()) {
			g.blit(RenderPipelines.GUI_TEXTURED, RUBY_TEXTURE, b.x() + 5, b.y() + 5, 0f, 0f, 12, 9, 12, 9);
		} else {
			DialogUi.label(g, font, b.at(4, 0, 28, b.h()), "红宝石", 0xFFFFA7AA, false);
		}
		boolean empty = price.amount() == 0;
		Component text = BeyondNativeText.label(empty ? "输入总价" : price.display());
		g.text(font, text, b.right() - 8 - font.width(text), b.y() + 6,
			empty ? 0xFFBBBBBB : DialogUi.WHITE, false);
		if (!busy && System.currentTimeMillis() / 500L % 2 == 0) {
			DialogUi.fill(g, b.at(b.w() - 6, 5, 1, 10), DialogUi.WHITE);
		}
	}

	private void drawConfirm(GuiGraphicsExtractor g, boolean ready, int mx, int my) {
		Box b = layout.confirm();
		if (ready && b.contains(mx, my)) g.requestCursor(CursorTypes.POINTING_HAND);
		int tint = ready ? DialogUi.WHITE : 0xFF999999;
		if (hasConfirm) {
			// 与 trading 字形共用 256 单位坐标，兼容服务器原图和 LF 的 2 倍分辨率图。
			g.enableScissor(b.x(), b.y(), b.right(), b.bottom());
			try {
				g.blit(RenderPipelines.GUI_TEXTURED, CONFIRM, b.x() - 62, b.y() - 25,
					0f, 0f, 256, 256, 256, 256, tint);
			} finally {
				g.disableScissor();
			}
		} else {
			g.blit(RenderPipelines.GUI_TEXTURED, CHECK, b.x() + 9, b.y(), 0f, 0f, 34, 16, 34, 16, tint);
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
		if (AuctionQuickList.listingInProgress() || RequestConfirmScreen.active()) return true;
		if (!MouseButtons.isLeft(event.button())) return super.mouseClicked(event, doubled);
		double x = event.x(), y = event.y();
		if (layout.close().contains(x, y)) {
			onClose();
			return true;
		}
		if (allowReplace) return true;
		if (event.hasShiftDown() && layout.listingRow().contains(x, y) && selection.returnSelected()) {
			hint = "";
			return true;
		}
		if (!refreshSelection()) return true;
		if (layout.confirm().contains(x, y)) {
			submit();
			return true;
		}
		if (layout.item().contains(x, y)) selection.place();
		else if (!selection.carried().isEmpty()) selection.putBack();
		else selection.pick(layout.indexAt(x, y), event.hasShiftDown());
		hint = "";
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (AuctionQuickList.listingInProgress() || RequestConfirmScreen.active()) return true;
		if (allowReplace || event.isEscape()) return super.keyPressed(event);
		if (!refreshSelection()) return true;
		int key = event.key();
		if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
			submit();
			return true;
		}
		if (key == InputConstants.KEY_BACKSPACE) {
			price.backspace();
			hint = "";
			return true;
		}
		int digit;
		if (key >= InputConstants.KEY_1 && key <= InputConstants.KEY_9) digit = key - InputConstants.KEY_1 + 1;
		else if (key >= InputConstants.KEY_NUMPAD1 && key <= InputConstants.KEY_NUMPAD9) digit = key - InputConstants.KEY_NUMPAD1 + 1;
		else if (key == InputConstants.KEY_0 || key == InputConstants.KEY_NUMPAD0) digit = 0;
		else return super.keyPressed(event);
		hint = "";
		if (!price.append(digit)) showHint(price.amount() == 0 ? "价格须大于零" : "价格最多 9 位");
		return true;
	}

	private void submit() {
		if (!selection.ready()) {
			showHint(!selection.carried().isEmpty() ? "点击左格放入物品"
				: selection.selected().isEmpty() ? "请先选择物品" : "请输入总价");
			return;
		}
		hint = "";
		AuctionQuickList.submit(selection.selectedFrom(), price.amount(), selection.selected());
	}

	private void showHint(String message) {
		hint = message;
		hintUntil = System.currentTimeMillis() + 2000L;
	}

	@Override
	public void onClose() {
		if (closeHandled || AuctionQuickList.listingInProgress()) return;
		closeHandled = true;
		// setScreen 前放开拦截，且绝不恢复已关闭的服务端容器。
		allowReplace = true;
		if (minecraft.player != null && parent.getMenu() == minecraft.player.containerMenu) {
			minecraft.gui.setScreen(parent);
		} else {
			super.onClose();
		}
	}

	/** 红宝石原图 12×9，1:1 注册成动态纹理后按像素 blit。 */
	private static boolean loadRuby() {
		if (!rubyTried) {
			rubyTried = true;
			try {
				Minecraft minecraft = Minecraft.getInstance();
				var resource = minecraft.getResourceManager().getResource(RUBY_SOURCE).orElse(null);
				if (resource == null) {
					OrQol.LOGGER.warn("[ORQoL] 上架窗口贴图找不到：{}", RUBY_SOURCE);
					return false;
				}
				NativeImage image;
				try (var in = resource.open()) {
					image = NativeImage.read(in);
				}
				DynamicTexture texture = new DynamicTexture(() -> RUBY_TEXTURE.toString(), image);
				minecraft.getTextureManager().register(RUBY_TEXTURE, texture);
				rubyLoaded = true;
			} catch (Throwable t) {
				OrQol.LOGGER.warn("[ORQoL] 上架窗口贴图加载失败：{}", RUBY_SOURCE, t);
			}
		}
		return rubyLoaded;
	}
}
