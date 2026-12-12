package com.orqol.gui;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/**
 * 复刻 Origin Realms 的头像合成（avatar_vars.glsl 的 Java 版）：
 * 取 64×64 皮肤 → 采样 8×8 脸部（帽子层优先）→ HSL 压暗 → 暖色柔光 → 底行阴影 → 白色描边，
 * 产出 14×14 像素数组供界面直接绘制。
 */
public final class OrAvatar {
	public static final int SIZE = 14;

	private static final Map<String, int[]> CACHE = new HashMap<>();

	private OrAvatar() {
	}

	/** 返回 14×14 的 ARGB 像素（行优先）；失败返回 null。 */
	public static int[] pixels(String name) {
		if (name == null || name.isEmpty()) {
			return null;
		}
		int[] cached = CACHE.get(name);
		if (cached != null) {
			return cached;
		}
		try {
			Identifier skin = skinTexture(name);
			InputStream in = Minecraft.getInstance().getResourceManager().getResource(skin).orElseThrow().open();
			BufferedImage img = javax.imageio.ImageIO.read(in);
			in.close();
			if (img == null) {
				return null;
			}
			int[] out = compose(img);
			CACHE.put(name, out);
			return out;
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static Identifier skinTexture(String name) {
		Minecraft minecraft = Minecraft.getInstance();
		net.minecraft.client.multiplayer.PlayerInfo info = minecraft.getConnection() == null ? null
			: minecraft.getConnection().getPlayerInfo(name);
		if (info != null && info.getSkin() != null && info.getSkin().body() != null) {
			return info.getSkin().body().texturePath();
		}
		return Identifier.fromNamespaceAndPath("minecraft", "textures/entity/player/wide/steve.png");
	}

	private static int[] compose(BufferedImage img) {
		int[] out = new int[SIZE * SIZE];
		for (int y = 0; y < SIZE; y++) {
			for (int x = 0; x < SIZE; x++) {
				// 14×14 目标映射回皮肤 8×8 脸部（y=13 为底行阴影）。
				int sx = 8 + Math.min(7, x * 8 / SIZE);
				int sy = 8 + Math.min(7, Math.min(y, SIZE - 2) * 8 / SIZE);
				int argb = facePixel(img, sx, sy);
				double[] hsl = rgbToHsl(argb);
				hsl[1] = clamp(hsl[1] - 0.08);
				hsl[2] = clamp(hsl[2] - 0.12);
				int rgb = hslToRgb(hsl[0], hsl[1], hsl[2]);
				rgb = softLight(rgb, 0xE3C78C, 0.30);
				if (y == SIZE - 1) {
					rgb = hslShift(rgb, -0.12, -0.36);   // 底行阴影
				}
				boolean border = x == 0 || x == SIZE - 1 || y == 0 || y == SIZE - 2;
				if (border) {
					rgb = whiteSoftLight(rgb);           // 描边 = 每通道 sqrt 提亮
				}
				out[y * SIZE + x] = 0xFF000000 | rgb;
			}
		}
		return out;
	}

	private static int facePixel(BufferedImage img, int sx, int sy) {
		int hat = img.getRGB(40 + sx, 8 + sy);
		if (((hat >>> 24) & 0xFF) > 8) {
			return hat;
		}
		return img.getRGB(sx, sy);
	}

	private static double clamp(double v) {
		return Math.max(0.0, Math.min(1.0, v));
	}

	private static int whiteSoftLight(int rgb) {
		int r = (int) Math.round(Math.sqrt(((rgb >> 16) & 0xFF) / 255.0) * 255.0);
		int g = (int) Math.round(Math.sqrt(((rgb >> 8) & 0xFF) / 255.0) * 255.0);
		int b = (int) Math.round(Math.sqrt((rgb & 0xFF) / 255.0) * 255.0);
		return (r << 16) | (g << 8) | b;
	}

	private static int softLight(int rgb, int tint, double amount) {
		int tr = (tint >> 16) & 0xFF;
		int tg = (tint >> 8) & 0xFF;
		int tb = tint & 0xFF;
		int r = (int) (((rgb >> 16) & 0xFF) * (1 - amount) + tr * amount);
		int g = (int) (((rgb >> 8) & 0xFF) * (1 - amount) + tg * amount);
		int b = (int) ((rgb & 0xFF) * (1 - amount) + tb * amount);
		return (r << 16) | (g << 8) | b;
	}

	private static int hslShift(int rgb, double ds, double dl) {
		double[] hsl = rgbToHsl(rgb);
		return hslToRgb(hsl[0], clamp(hsl[1] + ds), clamp(hsl[2] + dl));
	}

	private static double[] rgbToHsl(int rgb) {
		double r = ((rgb >> 16) & 0xFF) / 255.0;
		double g = ((rgb >> 8) & 0xFF) / 255.0;
		double b = (rgb & 0xFF) / 255.0;
		double max = Math.max(r, Math.max(g, b));
		double min = Math.min(r, Math.min(g, b));
		double l = (max + min) / 2.0;
		double h = 0.0;
		double s = 0.0;
		if (max > min) {
			double d = max - min;
			s = l > 0.5 ? d / (2.0 - max - min) : d / (max + min);
			if (max == r) {
				h = (g - b) / d + (g < b ? 6.0 : 0.0);
			} else if (max == g) {
				h = (b - r) / d + 2.0;
			} else {
				h = (r - g) / d + 4.0;
			}
			h /= 6.0;
		}
		return new double[] {h, s, l};
	}

	private static int hslToRgb(double h, double s, double l) {
		double r;
		double g;
		double b;
		if (s == 0.0) {
			r = g = b = l;
		} else {
			double q = l < 0.5 ? l * (1 + s) : l + s - l * s;
			double p = 2 * l - q;
			r = hue(p, q, h + 1.0 / 3.0);
			g = hue(p, q, h);
			b = hue(p, q, h - 1.0 / 3.0);
		}
		return ((int) Math.round(r * 255) << 16) | ((int) Math.round(g * 255) << 8) | (int) Math.round(b * 255);
	}

	private static double hue(double p, double q, double t) {
		double tt = t < 0 ? t + 1 : (t > 1 ? t - 1 : t);
		if (tt < 1.0 / 6.0) {
			return p + (q - p) * 6 * tt;
		}
		if (tt < 0.5) {
			return q;
		}
		if (tt < 2.0 / 3.0) {
			return p + (q - p) * (2.0 / 3.0 - tt) * 6;
		}
		return p;
	}
}
