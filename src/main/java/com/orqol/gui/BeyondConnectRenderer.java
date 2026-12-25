package com.orqol.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** 使用官网头图。常规连接播放叶片进度动画，彩蛋显示宠物脚印。 */
public final class BeyondConnectRenderer {
	private static final Logger LOGGER = LoggerFactory.getLogger("ORQoL");
	private static final Identifier THROBBER = RealmsUi.texture("connect/leaf");
	private static final Identifier WALKING = RealmsUi.texture("connect/paws");
	private static final String TIPS_RESOURCE = "/assets/orqol/loading_tips.txt";
	private static final String FALLBACK_TIP = "欢迎来到 Origin Realms！";
	/** FancyMenu text_v2 的 TEXT_INSET(1) + text_border(2) 让文字块距元素顶部 3px；参考截图实测。 */
	private static final int TEXT_TOP_INSET = 3;
	private static final int THROBBER_FRAMES = 8;
	private static final int THROBBER_COLS = 4;
	private static final int THROBBER_SIZE = 32;
	private static final long THROBBER_FRAME_MS = 100L;
	private static final int THROBBER_SHEET_WIDTH = 128;
	private static final int THROBBER_SHEET_HEIGHT = 64;
	private static final int WALKING_FRAMES = 30;
	private static final int WALKING_COLS = 6;
	private static final int WALKING_SIZE = 32;
	private static final int WALKING_SHEET_WIDTH = 192;
	private static final int WALKING_SHEET_HEIGHT = 160;
	private static final int[] WALKING_FRAME_MS = {
		30, 40, 30, 30, 40, 30, 30, 40, 30, 30, 40, 30, 30, 40, 30,
		30, 40, 30, 30, 40, 30, 30, 40, 30, 30, 40, 30, 30, 40, 40
	};
	private static final int WALKING_TOTAL_MS = sum(WALKING_FRAME_MS);

	private static volatile List<String> tips;

	private BeyondConnectRenderer() {
	}

	public static void renderConnect(GuiGraphicsExtractor graphics, int width, int height, boolean walking,
			long seed) {
		BeyondConnectLayout.ConnectLayout layout = BeyondConnectLayout.connect(width, height);
		RealmsUi.transitionBackground(graphics, width, height);
		drawBrand(graphics, layout.brandUrl(), layout.brandLogo());
		if (walking) {
			drawWalking(graphics, layout.walking());
		} else {
			drawThrobber(graphics, layout.throbber());
		}
		long now = Util.getMillis();
		drawTip(graphics, layout.tips(), MenuText.tr(selectTip(seed, now)), 2);
	}

	public static void renderDisconnected(GuiGraphicsExtractor graphics, int width, int height,
			Component reason) {
		BeyondConnectLayout.DisconnectedLayout layout = BeyondConnectLayout.disconnected(width, height);
		RealmsUi.transitionBackground(graphics, width, height);
		drawBrand(graphics, layout.brandUrl(), layout.brandLogo());

		BeyondConnectLayout.Box box = layout.text();
		Font font = net.minecraft.client.Minecraft.getInstance().font;
		int centerX = box.x() + box.width() / 2;
		int y = box.y() + TEXT_TOP_INSET;
		Component title = Component.literal(MenuText.tr("连接失败"))
			.withStyle(style -> style.withColor(net.minecraft.ChatFormatting.RED).withBold(true));
		for (FormattedCharSequence line : font.split(title, box.width())) {
			drawCenteredLine(graphics, font, line, centerX, y, 0xFFFFFFFF, true);
			y += font.lineHeight + 1;
		}
		y += font.lineHeight + 1; // source has %n%%n% between title and reason
		Component coloredReason = reason == null
			? Component.empty()
			: reason.copy().withStyle(net.minecraft.ChatFormatting.GRAY);
		for (FormattedCharSequence line : font.split(coloredReason, box.width())) {
			drawCenteredLine(graphics, font, line, centerX, y, 0xFFFFFFFF, true);
			y += font.lineHeight + 1;
		}
	}

	/** 地址编辑、领域重配和地图加载复用连接界面的头图和字标。 */
	public static void drawBrandBackground(GuiGraphicsExtractor graphics, int width, int height) {
		BeyondConnectLayout.ConnectLayout layout = BeyondConnectLayout.connect(width, height);
		RealmsUi.transitionBackground(graphics, width, height);
		drawBrand(graphics, layout.brandUrl(), layout.brandLogo());
	}

	private static void drawBrand(GuiGraphicsExtractor graphics, BeyondConnectLayout.Box url,
			BeyondConnectLayout.Box logo) {
		blit(graphics, RealmsUi.LOGO, logo, 432, 216);
		Font font = net.minecraft.client.Minecraft.getInstance().font;
		String domain = "originrealms.com";
		graphics.text(font, domain, url.x() + (url.width() - font.width(domain)) / 2,
			url.y(), 0xFFC6C6C6, true);
	}

	private static void drawThrobber(GuiGraphicsExtractor graphics, BeyondConnectLayout.Box box) {
		long now = Util.getMillis();
		int frame = (int) ((now % (THROBBER_FRAME_MS * THROBBER_FRAMES)) / THROBBER_FRAME_MS);
		drawFrame(graphics, THROBBER, box, THROBBER_SIZE, THROBBER_COLS, THROBBER_SHEET_WIDTH,
			THROBBER_SHEET_HEIGHT, frame);
	}

	private static void drawWalking(GuiGraphicsExtractor graphics, BeyondConnectLayout.Box box) {
		long now = Util.getMillis();
		int frame = frameAt(now % WALKING_TOTAL_MS, WALKING_FRAME_MS);
		drawFrame(graphics, WALKING, box, WALKING_SIZE, WALKING_COLS, WALKING_SHEET_WIDTH,
			WALKING_SHEET_HEIGHT, frame);
	}

	private static int frameAt(long elapsed, int[] durations) {
		int remaining = (int) Math.max(0L, elapsed);
		for (int i = 0; i < durations.length; i++) {
			if (remaining < durations[i]) {
				return i;
			}
			remaining -= durations[i];
		}
		return durations.length - 1;
	}

	private static void drawFrame(GuiGraphicsExtractor graphics, Identifier texture,
			BeyondConnectLayout.Box box, int frameSize, int columns, int sheetWidth, int sheetHeight, int frame) {
		int u = (frame % columns) * frameSize;
		int v = (frame / columns) * frameSize;
		graphics.blit(RenderPipelines.GUI_TEXTURED, texture, box.x(), box.y(), u, v,
			box.width(), box.height(), frameSize, frameSize, sheetWidth, sheetHeight);
	}

	private static void drawTip(GuiGraphicsExtractor graphics, BeyondConnectLayout.Box box, String tip,
			int lineSpacing) {
		Font font = net.minecraft.client.Minecraft.getInstance().font;
		int centerX = box.x() + box.width() / 2;
		int y = box.y() + TEXT_TOP_INSET;
		for (FormattedCharSequence line : font.split(Component.literal(tip), box.width())) {
			if (y + font.lineHeight > box.y() + box.height()) {
				break;
			}
			drawCenteredLine(graphics, font, line, centerX, y, 0xFFFFFFFF, true);
			y += font.lineHeight + lineSpacing;
		}
	}

	private static void drawCenteredLine(GuiGraphicsExtractor graphics, Font font,
			FormattedCharSequence line, int centerX, int y, int color, boolean shadow) {
		int x = centerX - font.width(line) / 2;
		graphics.text(font, line, x, y, color, shadow);
	}

	private static void blit(GuiGraphicsExtractor graphics, Identifier texture, BeyondConnectLayout.Box box,
			int sourceWidth, int sourceHeight) {
		if (box.width() <= 0 || box.height() <= 0) {
			return;
		}
		graphics.blit(RenderPipelines.GUI_TEXTURED, texture, box.x(), box.y(), 0.0F, 0.0F,
			box.width(), box.height(), sourceWidth, sourceHeight, sourceWidth, sourceHeight);
	}

	/** 与 FancyMenu 的 {@code randomtext} 相同：每 10 秒按 interval 换一条，按屏幕种子选。 */
	static String selectTip(long seed, long nowMillis) {
		List<String> all = loadTips();
		long bucket = Math.floorDiv(nowMillis, 10_000L);
		Random random = new Random(seed ^ (bucket * 0x9E3779B97F4A7C15L));
		return all.get(random.nextInt(all.size()));
	}

	private static List<String> loadTips() {
		List<String> cached = tips;
		if (cached != null) {
			return cached;
		}
		List<String> loaded = new ArrayList<>();
		try (InputStream in = BeyondConnectRenderer.class.getResourceAsStream(TIPS_RESOURCE)) {
			if (in != null) {
				try (BufferedReader reader = new BufferedReader(
						new InputStreamReader(in, StandardCharsets.UTF_8))) {
					String line;
					while ((line = reader.readLine()) != null) {
						String trimmed = line.trim();
						if (!trimmed.isEmpty()) {
							loaded.add(trimmed);
						}
					}
				}
			}
		} catch (Throwable t) {
			LOGGER.warn("[ORQoL] failed to read loading tips", t);
		}
		if (loaded.isEmpty()) {
			loaded.add(FALLBACK_TIP);
		}
		List<String> immutable = List.copyOf(loaded);
		tips = immutable;
		return immutable;
	}

	private static int sum(int[] values) {
		int total = 0;
		for (int value : values) {
			total += value;
		}
		return total;
	}
}
