package com.orqol.gui;

import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 使用原版加载生命周期和进度，背景与加入服务器一致。 */
public final class BeyondLoadingOverlay {
	private static final Logger LOGGER = LoggerFactory.getLogger("ORQoL");
	private static boolean warned;

	public static void beginLoad() {
		warned = false;
	}

	private BeyondLoadingOverlay() {
	}

	/** 每次渲染前检查；配置/安全模式与异常都在这里兜住，保证加载覆盖层本身不被拖垮。 */
	public static boolean enabled() {
		if (warned) return false;
		try {
			OrqolConfig config = OrqolConfig.get();
			return config != null && config.beyondLoadingScreen && !config.safeMode;
		} catch (Throwable t) {
			return false;
		}
	}

	public static void render(GuiGraphicsExtractor graphics, float progress) {
		if (warned || Minecraft.getInstance() == null || graphics == null) {
			return;
		}
		try {
			int width = graphics.guiWidth();
			int height = graphics.guiHeight();
			BeyondLoadingLayout.Layout layout = BeyondLoadingLayout.compute(width, height);

			RealmsUi.transitionBackground(graphics, width, height);
			RealmsUi.draw(graphics, RealmsUi.LOGO, layout.brandLogo());
			drawBar(graphics, layout.loadingBar(), progress);
		} catch (Throwable t) {
			if (!warned) {
				warned = true;
				LOGGER.warn("[ORQoL] Beyond loading overlay failed to render once; falling back to vanilla loading screen", t);
			}
		}
	}

	private static void drawBar(GuiGraphicsExtractor graphics, RealmsCanvas.Box box, float progress) {
		if (box.width() <= 4 || box.height() <= 4) {
			return;
		}
		int x = box.x();
		int y = box.y();
		int right = x + box.width();
		int bottom = y + box.height();
		graphics.fill(x, y, right, bottom, 0xFF000000);
		graphics.fill(x + 1, y + 1, right - 1, bottom - 1, 0xFF383838);
		int fill = BeyondLoadingLayout.barFillWidth(box.width(), progress);
		if (fill > 0) {
			graphics.fill(x + 2, y + 2, x + 2 + fill, bottom - 2, 0xFF59B347);
			graphics.fill(x + 2, y + 2, x + 2 + fill, y + 3, 0xFFABE061);
		}
	}
}
