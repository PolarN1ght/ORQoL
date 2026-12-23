package com.orqol.gui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.InputConstants;
import com.orqol.OrQol;
import com.orqol.client.AuctionQuickList;
import com.orqol.client.InventorySnapshot;
import com.orqol.gui.DialogLayout.Box;
import com.orqol.gui.DialogUi.Tone;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** 快速上架。只操作背包快照的副本，核对原格和数量后才交给上架流程。 */
public final class AuctionListScreen extends Screen {
	private static final Identifier INVENTORY_TEXTURE =
		Identifier.fromNamespaceAndPath("minecraft", "textures/gui/container/inventory.png");
	private static final Identifier RUBY_TEXTURE = OrQol.id("auction_ruby");
	private static final Identifier RUBY_SOURCE =
		Identifier.fromNamespaceAndPath("minecraft", "textures/custom_ui/ruby_icon.png");

	private static boolean rubyTried;
	private static boolean rubyLoaded;
	private DialogLayout.Auction layout;

	private static Screen previousScreen;
	private static boolean allowReplace;
	private static String status = "";

	private final ListingPrice price = new ListingPrice();
	private boolean closeHandled;
	private ItemStack selected = ItemStack.EMPTY;
	private int selectedFrom = -1;
	private ItemStack carried = ItemStack.EMPTY;
	private int carriedFrom = -1;
	private String hint = "";
	private long hintUntil;

	public AuctionListScreen() {
		super(Component.literal("快速上架"));
	}

	/** 快速上架窗口是不是正在显示（服务器 GUI 想顶掉它时用来拦截）。 */
	public static boolean isVisible() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft != null && minecraft.gui != null
			&& minecraft.gui.screen() instanceof AuctionListScreen;
	}

	/** 窗口可见且还没进入「收尾重开」阶段时，服务器界面不要抢显示。 */
	public static boolean blocksContainerScreens() {
		return isVisible() && !allowReplace;
	}

	/** 打开窗口前记下正在显示的拍卖行界面：窗口画在它上面，ESC 时原样退回。 */
	public static void setPreviousScreen(Screen screen) {
		previousScreen = screen;
		allowReplace = false;
		status = "";
	}

	/** 收尾：下一个服务器界面（auctionhouse 重开的拍卖行）允许顶掉本窗口。 */
	public static void allowReplaceNext() {
		allowReplace = true;
	}

	/** 窗口下方提示的临时状态（例如「上架中…」）。 */
	public static void setStatus(String text) {
		status = text == null ? "" : text;
	}

	@Override
	protected void init() {
		layout = DialogLayout.auction(width, height);
		closeHandled = false;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	/** 第一层：把下面那个拍卖行界面原样画出来——窗口是盖在它上面的浮层，不关它。 */
	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		Screen previous = previousScreen;
		if (previous != null) {
			try {
				previous.extractBackground(g, mouseX, mouseY, partialTick);
			} catch (Throwable ignored) {
			}
		}
	}

	/** 下层界面 → 遮罩 + 窗口底板 → 贴图和物品。 */
	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		Screen previous = previousScreen;
		if (previous != null) {
			try {
				previous.extractRenderState(g, -1, -1, partialTick);
			} catch (Throwable ignored) {
			}
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null) {
			return;
		}

		boolean busy = AuctionQuickList.listingInProgress();
		boolean ready = !busy && !allowReplace && carried.isEmpty() && !selected.isEmpty() && price.amount() > 0;
		g.nextStratum();
		g.fill(0, 0, width, height, 0x99000000);
		Box panel = layout.panel();
		DialogUi.panel(g, font, panel, "快速上架", false);
		DialogUi.icon(g, panel, NavigatorButtons.Slot.AUCTION);
		if (!busy) DialogUi.close(g, layout.close(), layout.close().contains(mouseX, mouseY));
		drawSelection(g, mouseX, mouseY);
		drawPrice(g, busy);
		drawHint(g, busy);
		DialogUi.button(g, font, layout.cancel(), "取消", busy ? Tone.DISABLED : Tone.GRAY,
			layout.cancel().contains(mouseX, mouseY));
		DialogUi.button(g, font, layout.confirm(), busy ? "上架中" : "确认上架",
			ready ? Tone.GREEN : Tone.DISABLED, layout.confirm().contains(mouseX, mouseY));

		Box inv = layout.inventory();
		g.blit(RenderPipelines.GUI_TEXTURED, INVENTORY_TEXTURE, inv.x(), inv.y(), 7, 83, 162, 76, 256, 256);
		int hover = layout.indexAt(mouseX, mouseY);
		ItemStack tooltip = layout.item().contains(mouseX, mouseY) || layout.name().contains(mouseX, mouseY)
			? selected : ItemStack.EMPTY;
		g.nextStratum();
		if (!selected.isEmpty()) drawStack(g, selected, layout.item().inset(4));
		for (int index = 0; index < 36; index++) {
			Box b = layout.slot(index);
			if (index == selectedFrom || index == carriedFrom) {
				g.outline(b.x(), b.y(), b.w(), b.h(), index == selectedFrom ? 0xFF448039 : DialogUi.WHITE);
				continue;
			}
			ItemStack stack = InventorySnapshot.item(minecraft, index);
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
		}
	}

	private void drawStack(GuiGraphicsExtractor g, ItemStack stack, Box box) {
		g.item(stack, box.x(), box.y());
		g.itemDecorations(font, stack, box.x(), box.y());
	}

	private void drawSelection(GuiGraphicsExtractor g, int mx, int my) {
		Box b = layout.item();
		DialogUi.fill(g, b, b.contains(mx, my) ? DialogUi.WHITE : DialogUi.BLACK);
		DialogUi.fill(g, b.inset(1), selected.isEmpty() ? 0xFF636363 : 0xFFABE061);
		DialogUi.fill(g, b.inset(2), 0xFF8B8B8B);
		if (selected.isEmpty()) DialogUi.label(g, font, b, "+", DialogUi.WHITE, true);
		ItemStack stack = carried.isEmpty() ? selected : carried;
		String name = stack.isEmpty() ? "选择上架物品" : stack.getHoverName().getString();
		if (font.width(name) > layout.name().w()) {
			name = font.plainSubstrByWidth(name, layout.name().w() - font.width("…")) + "…";
		}
		String detail = stack.isEmpty() ? "点击背包物品，再放入左格"
			: !carried.isEmpty() ? "点击左格放入物品" : "数量 × " + selected.getCount() + "  ·  点击左格取回";
		DialogUi.label(g, font, layout.name(), name, DialogUi.INK, false);
		DialogUi.label(g, font, layout.quantity(), detail, DialogUi.MUTED, false);
	}

	private void drawPrice(GuiGraphicsExtractor g, boolean busy) {
		Box b = layout.price();
		DialogUi.label(g, font, layout.panel().at(8, 59, 42, 19), "上架价格", DialogUi.INK, false);
		DialogUi.fill(g, b, DialogUi.BLACK);
		DialogUi.fill(g, b.inset(1), 0xFF373737);
		if (loadRuby()) {
			g.blit(RenderPipelines.GUI_TEXTURED, RUBY_TEXTURE, b.x() + 5, b.y() + 5, 0f, 0f, 12, 9, 12, 9);
		} else {
			DialogUi.label(g, font, b.at(4, 0, 28, b.h()), "红宝石", 0xFFFFA7AA, false);
		}
		String text = price.amount() == 0 ? "输入价格" : price.display();
		g.text(font, text, b.right() - 8 - font.width(text), b.y() + 5,
			price.amount() == 0 ? 0xFFBBBBBB : DialogUi.WHITE, false);
		if (!busy && System.currentTimeMillis() / 500L % 2 == 0) {
			DialogUi.fill(g, b.at(b.w() - 6, 5, 1, 9), DialogUi.WHITE);
		}
	}

	private void drawHint(GuiGraphicsExtractor g, boolean busy) {
		boolean error = !hint.isEmpty() && System.currentTimeMillis() < hintUntil;
		String message;
		if (busy) message = "正在上架，请稍候…";
		else if (allowReplace) message = "正在返回拍卖行…";
		else if (error) message = hint;
		else if (!status.isEmpty()) message = status;
		else if (!carried.isEmpty()) message = "点击背包可取消拿取";
		else if (selected.isEmpty()) message = "Shift + 左键可直接选中物品";
		else if (price.amount() == 0) message = "使用数字键输入，退格键修改";
		else message = "请核对数量和价格，回车上架";
		boolean warn = !busy && !allowReplace && (error || !status.isEmpty());
		DialogUi.label(g, font, layout.hint(), message, warn ? DialogUi.ERROR : DialogUi.MUTED, true);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
		if (AuctionQuickList.listingInProgress() || RequestConfirmScreen.active()) return true;
		if (!MouseButtons.isLeft(event.button())) return super.mouseClicked(event, doubled);
		double x = event.x(), y = event.y();
		if (layout.close().contains(x, y) || layout.cancel().contains(x, y)) {
			onClose();
			return true;
		}
		if (allowReplace) return true;
		if (layout.confirm().contains(x, y)) {
			submit();
			return true;
		}
		int index = layout.indexAt(x, y);
		if (layout.item().contains(x, y)) {
			if (!carried.isEmpty()) selectCarried();
			else if (!selected.isEmpty()) {
				carried = selected;
				carriedFrom = selectedFrom;
				selected = ItemStack.EMPTY;
				selectedFrom = -1;
				price.clear();
			}
		} else if (!carried.isEmpty()) {
			clearCarried();
		} else if (index >= 0 && index != selectedFrom) {
			ItemStack stack = InventorySnapshot.item(minecraft, index);
			if (!stack.isEmpty()) {
				carried = stack.copy();
				carriedFrom = index;
				if (event.hasShiftDown()) selectCarried();
			}
		}
		hint = status = "";
		return true;
	}

	private void selectCarried() {
		if (!selected.isEmpty() && selectedFrom != carriedFrom) price.clear();
		selected = carried;
		selectedFrom = carriedFrom;
		clearCarried();
	}

	private void clearCarried() {
		carried = ItemStack.EMPTY;
		carriedFrom = -1;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (AuctionQuickList.listingInProgress() || RequestConfirmScreen.active()) return true;
		if (allowReplace) return super.keyPressed(event);
		int key = event.key();
		if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
			submit();
			return true;
		}
		if (key == InputConstants.KEY_BACKSPACE) {
			price.backspace();
			hint = status = "";
			return true;
		}
		int digit;
		if (key >= InputConstants.KEY_1 && key <= InputConstants.KEY_9) digit = key - InputConstants.KEY_1 + 1;
		else if (key >= InputConstants.KEY_NUMPAD1 && key <= InputConstants.KEY_NUMPAD9) digit = key - InputConstants.KEY_NUMPAD1 + 1;
		else if (key == InputConstants.KEY_0 || key == InputConstants.KEY_NUMPAD0) digit = 0;
		else return super.keyPressed(event);
		hint = status = "";
		if (!price.append(digit)) showHint(price.amount() == 0 ? "价格须大于零" : "价格最多 9 位，请核对金额");
		return true;
	}

	private void submit() {
		if (AuctionQuickList.listingInProgress() || allowReplace) return;
		if (!carried.isEmpty() || selected.isEmpty() || selectedFrom < 0) {
			showHint("请先把物品放入左上角物品格");
			return;
		}
		if (price.amount() == 0) {
			showHint("请输入 1 至 999,999,999 之间的价格");
			return;
		}
		if (minecraft == null || minecraft.player == null) return;
		ItemStack current = InventorySnapshot.item(minecraft, selectedFrom);
		if (current.isEmpty() || !ItemStack.isSameItemSameComponents(current, selected)
				|| current.getCount() != selected.getCount()) {
			showHint("物品或数量已变化，请重新选择");
			return;
		}
		hint = "";
		AuctionQuickList.submit(selectedFrom, price.amount());
	}

	private void showHint(String message) {
		hint = message;
		hintUntil = System.currentTimeMillis() + 2000L;
	}

	/**
	 * ESC 退出：拍卖行界面一直开着，直接把窗口拿掉退回它（不关容器、不发命令）。
	 *
	 * <p>注意必须先放开 {@code allowReplace}：恢复原界面的 {@code setScreen} 进来时，当前界面
	 * 还是本窗口，不放开的话会被 {@code GuiSetScreenMixin} 当成「服务器界面抢显示」拦掉，
	 * 表现就是第一次 ESC 只关了下层界面、要按第二次才关窗口。
	 */
	@Override
	public void onClose() {
		if (closeHandled) {
			return;   // 同一次 ESC 可能触发多次关闭请求，只处理第一次
		}
		closeHandled = true;
		if (AuctionQuickList.listingInProgress()) {
			closeHandled = false;
			return;   // 正在上架流程里，别打断
		}
		Minecraft minecraft = Minecraft.getInstance();
		Screen previous = previousScreen;
		previousScreen = null;
		status = "";
		if (minecraft != null && minecraft.gui != null && previous != null) {
			allowReplace = true;
			minecraft.gui.setScreen(previous);
			return;
		}
		allowReplace = false;
		super.onClose();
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
