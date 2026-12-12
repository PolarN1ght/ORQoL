package com.orqol.render.statue;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 把玩家皮肤烘焙成雕像材质（按调色板），用于光影下的命名雕像。
 *
 * <p>为什么需要：服务端资源包的 {@code entity} 核心着色器用 {@code rigStoneColor()} 把雕像材质
 * 量化成灰阶调色板（{@code RIG_STONE_PALETTES}）。Iris 换掉核心着色器后这一步也丢了，雕像会
 * 显示成玩家原本的皮肤颜色。这里在 Java 端复刻同一套量化。
 *
 * <p>材质种类由槽位决定，不是单独的贴图：{@code palette = slot / 6}，共
 * {@link StonePalette#PALETTE_COUNT} 组（{@code rig_vars.glsl} 的 {@code RIG_STONE_PARTS = 6}、
 * {@code RIG_PALETTE_COUNT = 29}）。同一张皮肤在不同材质下要各烘一张，所以缓存键是
 * 「皮肤贴图 + 调色板」。
 *
 * <p>算法逐行照抄 {@code rig.glsl}：
 * <pre>
 * value = dot(rgb, (0.299, 0.587, 0.114)) + 0.15 * (r - b)
 * range = 在整张图上每 4 像素采样（从 (2,2) 起）取 min/max，
 *         再用 mean ± 1.7*stddev 收窄，spread 下限 0.2
 * shade = clamp((value - low) / spread, 0, 0.999) * 10
 * 邻居修正：右边或下边的像素与当前色差 > 0.45 且不比当前暗，则 shade -= 1
 * 结果取 RIG_STONE_PALETTES[palette * 10 + shade]
 * </pre>
 *
 * <p>取不到皮肤像素时（例如皮肤不是动态贴图）直接返回原贴图，雕像退化成正常肤色而不是
 * 变透明或报错。
 */
public final class StoneTextureCache {
	private static final int MAX_CACHE = 128;
	private static final AtomicInteger COUNTER = new AtomicInteger();

	private static final Map<Key, Identifier> CACHE =
		new LinkedHashMap<>(16, 0.75F, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<Key, Identifier> eldest) {
				return size() > MAX_CACHE;
			}
		};

	private StoneTextureCache() {
	}

	/** 返回该皮肤 + 该调色板对应的雕像材质贴图；无法烘焙时返回原贴图。 */
	public static Identifier stone(Identifier skin, int palette) {
		if (skin == null) {
			return null;
		}
		int clamped = Math.max(0, Math.min(palette, StonePalette.PALETTE_COUNT - 1));
		synchronized (CACHE) {
			Key key = new Key(skin, clamped);
			Identifier cached = CACHE.get(key);
			if (cached != null) {
				return cached;
			}
			Identifier baked = bake(skin, clamped);
			CACHE.put(key, baked);
			return baked;
		}
	}

	private static Identifier bake(Identifier skin, int palette) {
		Minecraft minecraft = Minecraft.getInstance();
		AbstractTexture texture = minecraft.getTextureManager().getTexture(skin);
		NativeImage source = pixelsOf(skin, texture);
		if (source == null) {
			// 实在取不到像素，退回原皮肤（颜色不对但不会出错）。
			return skin;
		}
		boolean closeSource = !(texture instanceof DynamicTexture);
		try {
			return bakeFrom(skin, palette, source);
		} finally {
			if (closeSource) {
				try {
					source.close();
				} catch (Throwable ignored) {
					// 关不掉就算了，只是回收原生内存失败。
				}
			}
		}
	}

	/**
	 * 取皮肤像素。
	 *
	 * <p>玩家皮肤是运行时下载的 {@link DynamicTexture}，直接读；而**未命名雕像**用的往往是默认皮肤
	 * （Steve/Alex），它是资源包里的普通贴图、不是动态贴图，以前这里直接退回原贴图，导致
	 * 「未命名雕像不跟随材质调色板、始终保持默认颜色」。现在补一条从 ResourceManager 读 PNG 的路。
	 */
	private static NativeImage pixelsOf(Identifier skin, AbstractTexture texture) {
		if (texture instanceof DynamicTexture dynamic) {
			NativeImage pixels = dynamic.getPixels();
			if (pixels != null) {
				return pixels;
			}
		}
		try {
			var stack = Minecraft.getInstance().getResourceManager().getResourceStack(skin);
			if (stack.isEmpty()) {
				return null;
			}
			try (var stream = stack.get(0).open()) {
				return NativeImage.read(stream);
			}
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static Identifier bakeFrom(Identifier skin, int palette, NativeImage source) {
		Minecraft minecraft = Minecraft.getInstance();
		int width = source.getWidth();
		int height = source.getHeight();
		if (width <= 0 || height <= 0) {
			return skin;
		}
		int[] ramp = StonePalette.PALETTES[palette];
		double low = 10.0;
		double high = -10.0;
		double total = 0.0;
		double squares = 0.0;
		int count = 0;
		for (int y = 2; y < height; y += 4) {
			for (int x = 2; x < width; x += 4) {
				int pixel = source.getPixel(x, y);
				if (alpha(pixel) > 25) {
					double value = stoneValue(pixel);
					low = Math.min(low, value);
					high = Math.max(high, value);
					total += value;
					squares += value * value;
					count++;
				}
			}
		}
		if (count < 1) {
			return skin;
		}
		double mean = total / count;
		double spread = 1.7 * Math.sqrt(Math.max(squares / count - mean * mean, 0.0));
		low = Math.max(low, mean - spread);
		high = Math.min(high, mean + spread);
		double range = Math.max(high - low, 0.2);

		NativeImage out = new NativeImage(width, height, false);
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				int pixel = source.getPixel(x, y);
				int a = alpha(pixel);
				if (a == 0) {
					out.setPixel(x, y, 0);
					continue;
				}
				double value = stoneValue(pixel);
				int shade = (int) Math.min(Math.max((value - low) / range, 0.0) * 10.0, 9.0);
				// 邻居修正：与右边/下边差异明显、且自己不比它暗，就压暗一档（做出石头的明暗块面）。
				for (int i = 0; i < 2; i++) {
					int nx = Math.min(i == 0 ? x + 1 : x, width - 1);
					int ny = Math.min(i == 0 ? y : y + 1, height - 1);
					int other = source.getPixel(nx, ny);
					if (alpha(other) <= 25) {
						continue;
					}
					double change = Math.abs((pixel & 0xFF) - (other & 0xFF))
						+ Math.abs(((pixel >> 8) & 0xFF) - ((other >> 8) & 0xFF))
						+ Math.abs(((pixel >> 16) & 0xFF) - ((other >> 16) & 0xFF));
					if (change > 114.0 && value <= stoneValue(other)) {
						shade = Math.max(shade - 1, 0);
						break;
					}
				}
				out.setPixel(x, y, (a << 24) | ramp[shade]);
			}
		}
		Identifier id = Identifier.fromNamespaceAndPath("orqol",
			"statue/p" + palette + "_" + COUNTER.incrementAndGet());
		minecraft.getTextureManager().register(id, new DynamicTexture(id::toString, out));
		return id;
	}

	/** 与 rig.glsl 的 rigStoneValue 完全一致。 */
	private static double stoneValue(int pixel) {
		double r = (pixel & 0xFF) / 255.0;
		double g = ((pixel >> 8) & 0xFF) / 255.0;
		double b = ((pixel >> 16) & 0xFF) / 255.0;
		return r * 0.299 + g * 0.587 + b * 0.114 + 0.15 * (r - b);
	}

	private static int alpha(int pixel) {
		return (pixel >>> 24) & 0xFF;
	}

	private record Key(Identifier skin, int palette) {
	}
}
