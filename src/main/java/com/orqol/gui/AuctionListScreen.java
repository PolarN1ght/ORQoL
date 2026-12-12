package com.orqol.gui;

import com.mojang.blaze3d.platform.NativeImage;
import com.orqol.OrQol;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * 拍卖行「快速上架」窗口：上半部分三行容器（物品格 / 价格 / 确认按钮），下半部分是玩家背包。
 *
 * <p>入口是拍卖界面里的「+」格子（见 {@code AuctionPlusClickMixin}）；窗口打开时拍卖容器已经
 * 关掉，所以下半部分直接用玩家自己的 {@code inventoryMenu}（容器 0）显示、拿取，不依赖拍卖菜单
 * 有没有玩家槽位。
 *
 * <p>拖拽是纯客户端的：物品始终留在背包里，只是被「拿起」显示在鼠标上；确认时
 * {@link com.orqol.client.AuctionQuickList#submit} 才真正把格子里的物品换到主手并发
 * {@code /auction 价格} 两次。
 */
public final class AuctionListScreen extends Screen {
	private static final int SLOT = 18;
	private static final int GRID_COLS = 9;
	private static final int GRID_W = GRID_COLS * SLOT;
	private static final int TOP_ROWS = 3;
	private static final int TOP_H = TOP_ROWS * SLOT;
	private static final int INV_ROWS = 4;
	private static final int INV_H = INV_ROWS * SLOT;
	private static final int MARGIN = 8;
	private static final int INV_GAP = 8;
	private static final int PANEL_W = GRID_W + MARGIN * 2;
	private static final int PANEL_H = MARGIN + TOP_H + INV_GAP + INV_H + 6;

	/** 由原版方块/物品渲染的「确认」按钮贴图（语言包覆盖成中文）。 */
	private static final Identifier CONFIRM_TEXTURE = OrQol.id("auction_confirm");
	private static final Identifier CONFIRM_SOURCE =
		Identifier.fromNamespaceAndPath("minecraft", "textures/custom_ui/trading/trading_confirm.png");
	/** 512 版贴图里按钮本体（含 1px 描边）的相对位置，归一化后 256 版同样适用。 */
	private static final float CONFIRM_U0 = 62f / 256f;
	private static final float CONFIRM_V0 = 25f / 256f;
	private static final float CONFIRM_U1 = 114f / 256f;
	private static final float CONFIRM_V1 = 41f / 256f;

	private static AbstractTexture confirmTexture;
	private static boolean confirmTextureTried;

	private int panelX;
	private int panelY;
	private int gridX;
	private int gridY;

	private String price = "";
	private ItemStack selected = ItemStack.EMPTY;
	private int selectedFrom = -1;
	private ItemStack carried = ItemStack.EMPTY;
	private int carriedFrom = -1;
	private String hint = "";
	private long hintUntil;

	public AuctionListScreen() {
		super(Component.literal("快速上架"));
	}

	@Override
	protected void init() {
		panelX = (this.width - PANEL_W) / 2;
		panelY = (this.height - PANEL_H) / 2;
		gridX = panelX + MARGIN;
		gridY = panelY + MARGIN;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null) {
			return;
		}
		g.fill(0, 0, g.guiWidth(), g.guiHeight(), 0x99000000);
		drawFrame(g);
		drawTop(g);
		drawInventory(g, mouseX, mouseY);
		if (!carried.isEmpty()) {
			g.item(carried, mouseX - 8, mouseY - 8);
			g.itemDecorations(this.font, carried, mouseX - 8, mouseY - 8);
		}
		if (!hint.isEmpty() && System.currentTimeMillis() < hintUntil) {
			g.centeredText(this.font, hint, g.guiWidth() / 2, panelY + PANEL_H + 8, 0xFFFF7070);
		}
	}

	/** 好友弹窗同款边框：1px 深色描边 + 灰底 + 白内容区。 */
	private void drawFrame(GuiGraphicsExtractor g) {
		g.fill(panelX - 1, panelY - 1, panelX + PANEL_W + 1, panelY + PANEL_H + 1, 0xFF373737);
		g.fill(panelX, panelY, panelX + PANEL_W, panelY + PANEL_H, 0xFFC6C6C6);
		g.fill(panelX + 2, panelY + 2, panelX + PANEL_W - 2, panelY + PANEL_H - 2, 0xFFFFFFFF);
	}

	private void drawTop(GuiGraphicsExtractor g) {
		int itemX = gridX + 4 * SLOT;
		int itemY = gridY;
		drawSlot(g, itemX, itemY);
		if (!selected.isEmpty()) {
			g.item(selected, itemX + 1, itemY + 1);
			g.itemDecorations(this.font, selected, itemX + 1, itemY + 1);
		}

		String text = price.isEmpty() ? "0" : price;
		int priceRight = gridX + 6 * SLOT - 3;
		int priceY = gridY + SLOT + (SLOT - 9) / 2 + 1;
		g.text(this.font, text, priceRight - this.font.width(text), priceY,
			price.isEmpty() ? 0xFFA0A0A0 : 0xFF202020, false);

		drawConfirm(g);
	}

	private void drawConfirm(GuiGraphicsExtractor g) {
		int x = gridX + 3 * SLOT;
		int y = gridY + 2 * SLOT;
		ensureConfirmTexture();
		if (confirmTexture != null) {
			g.blit(confirmTexture.getTextureView(), confirmTexture.getSampler(),
				x + 1, y + 1, x + 53, y + 17, CONFIRM_U0, CONFIRM_V0, CONFIRM_U1, CONFIRM_V1);
		} else {
			g.fill(x + 1, y + 1, x + 53, y + 17, 0xFF3F9133);
			g.centeredText(this.font, "确认", x + 27, y + 6, 0xFFFFFFFF);
		}
	}

	private void drawInventory(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null) {
			return;
		}
		int invY = gridY + TOP_H + INV_GAP;
		for (int row = 0; row < INV_ROWS; row++) {
			for (int col = 0; col < GRID_COLS; col++) {
				int index = row < 3 ? 9 + row * 9 + col : col;
				int x = gridX + col * SLOT;
				int y = invY + row * SLOT;
				drawSlot(g, x, y);
				if (isHovering(x, y, mouseX, mouseY)) {
					g.outline(x, y, x + SLOT, y + SLOT, 0xFFFFFFFF);
				}
				if (index == selectedFrom || (!carried.isEmpty() && index == carriedFrom)) {
					continue;   // 已经拿在手上/放进格子里，原格留空
				}
				ItemStack stack = minecraft.player.getInventory().getItem(index);
				if (stack.isEmpty()) {
					continue;
				}
				g.item(stack, x + 1, y + 1);
				g.itemDecorations(this.font, stack, x + 1, y + 1);
			}
		}
	}

	private static void drawSlot(GuiGraphicsExtractor g, int x, int y) {
		g.fill(x, y, x + SLOT, y + SLOT, 0xFF373737);
		g.fill(x + 1, y + 1, x + SLOT - 1, y + SLOT - 1, 0xFF8B8B8B);
		g.fill(x + 1, y + 1, x + SLOT - 1, y + 2, 0xFF6E6E6E);
		g.fill(x + 1, y + 1, x + 2, y + SLOT - 1, 0xFF6E6E6E);
	}

	private static boolean isHovering(int x, int y, int mouseX, int mouseY) {
		return mouseX >= x && mouseX < x + SLOT && mouseY >= y && mouseY < y + SLOT;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
		if (event != null && event.button() == 1) {   // 26.3 的窗口是 SDL：左键 = 1
			double mx = event.x();
			double my = event.y();
			if (overConfirm(mx, my)) {
				submit();
				return true;
			}
			if (overItemSlot(mx, my)) {
				clickItemSlot();
				return true;
			}
			int index = inventoryIndexAt(mx, my);
			if (index >= 0) {
				clickInventory(index);
				return true;
			}
			if (!carried.isEmpty()) {
				carried = ItemStack.EMPTY;
				carriedFrom = -1;
				return true;
			}
		}
		return super.mouseClicked(event, doubled);
	}

	private void clickItemSlot() {
		if (!carried.isEmpty()) {
			selected = carried;
			selectedFrom = carriedFrom;
			carried = ItemStack.EMPTY;
			carriedFrom = -1;
		} else if (!selected.isEmpty()) {
			carried = selected;
			carriedFrom = selectedFrom;
			selected = ItemStack.EMPTY;
			selectedFrom = -1;
		}
	}

	private void clickInventory(int index) {
		if (!carried.isEmpty()) {
			carried = ItemStack.EMPTY;
			carriedFrom = -1;
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null) {
			return;
		}
		ItemStack stack = minecraft.player.getInventory().getItem(index);
		if (stack.isEmpty()) {
			return;
		}
		carried = stack.copy();
		carriedFrom = index;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event == null) {
			return super.keyPressed(null);
		}
		// 26.3 是 SDL：key() 是扫描码（ESC=41、回车=40/小键盘 88、退格=42、数字 30..39、小键盘 89..98）。
		if (event.isConfirmation()) {
			submit();
			return true;
		}
		int key = event.key();
		if (key == 42) {   // SDL_SCANCODE_BACKSPACE
			if (!price.isEmpty()) {
				price = price.substring(0, price.length() - 1);
			}
			return true;
		}
		if (key >= 30 && key <= 38) {   // 1..9
			appendDigit(key - 29);
			return true;
		}
		if (key == 39) {   // 0
			appendDigit(0);
			return true;
		}
		if (key >= 89 && key <= 97) {   // 小键盘 1..9
			appendDigit(key - 88);
			return true;
		}
		if (key == 98) {   // 小键盘 0
			appendDigit(0);
			return true;
		}
		return super.keyPressed(event);
	}

	private void appendDigit(int digit) {
		if (price.length() >= 9) {
			return;
		}
		if (price.isEmpty() && digit == 0) {
			return;
		}
		price = price + digit;
	}

	private long parsePrice() {
		if (price.isEmpty() || price.length() > 9) {
			return -1;
		}
		try {
			return Long.parseLong(price);
		} catch (NumberFormatException e) {
			return -1;
		}
	}

	private void submit() {
		if (selected.isEmpty() || selectedFrom < 0) {
			showHint("先把物品拖到上面的格子里");
			return;
		}
		long value = parsePrice();
		if (value <= 0 || value > 999_999_999L) {
			showHint("先输入价格（1 ~ 999,999,999）");
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null) {
			return;
		}
		ItemStack current = minecraft.player.getInventory().getItem(selectedFrom);
		if (current.isEmpty() || !ItemStack.isSameItemSameComponents(current, selected)
				|| current.getCount() != selected.getCount()) {
			showHint("物品已经不在原来的格子里了");
			return;
		}
		com.orqol.client.AuctionQuickList.submit(selectedFrom, value);
	}

	private void showHint(String message) {
		hint = message;
		hintUntil = System.currentTimeMillis() + 2000L;
	}

	private boolean overItemSlot(double mx, double my) {
		int x = gridX + 4 * SLOT;
		int y = gridY;
		return mx >= x && mx < x + SLOT && my >= y && my < y + SLOT;
	}

	private boolean overConfirm(double mx, double my) {
		int x = gridX + 3 * SLOT;
		int y = gridY + 2 * SLOT;
		return mx >= x && mx < x + 3 * SLOT && my >= y && my < y + SLOT;
	}

	private int inventoryIndexAt(double mx, double my) {
		int invY = gridY + TOP_H + INV_GAP;
		for (int row = 0; row < INV_ROWS; row++) {
			for (int col = 0; col < GRID_COLS; col++) {
				int x = gridX + col * SLOT;
				int y = invY + row * SLOT;
				if (isHovering(x, y, (int) mx, (int) my)) {
					return row < 3 ? 9 + row * 9 + col : col;
				}
			}
		}
		return -1;
	}

	@Override
	public void onClose() {
		com.orqol.client.AuctionQuickList.restorePrevious();
	}

	/** 「确认」按钮贴图按需从资源包读一次，做成动态纹理直接 blit（不走 GUI 图集）。 */
	private static void ensureConfirmTexture() {
		if (confirmTextureTried) {
			return;
		}
		confirmTextureTried = true;
		try {
			Minecraft minecraft = Minecraft.getInstance();
			var resource = minecraft.getResourceManager().getResource(CONFIRM_SOURCE).orElse(null);
			if (resource == null) {
				return;
			}
			NativeImage image;
			try (var in = resource.open()) {
				image = NativeImage.read(in);
			}
			DynamicTexture texture = new DynamicTexture(() -> "orqol auction confirm", image);
			minecraft.getTextureManager().register(CONFIRM_TEXTURE, texture);
			confirmTexture = texture;
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] 上架确认按钮贴图加载失败", t);
		}
	}
}
