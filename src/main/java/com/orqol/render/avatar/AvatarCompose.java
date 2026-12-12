package com.orqol.render.avatar;

/**
 * Origin Realms 14×14 头像合成，逐行对应服务端资源包的
 * {@code assets/minecraft/shaders/include/avatar.glsl} 与 {@code avatar_vars.glsl}。
 *
 * <p>纯数学、无任何 Minecraft 依赖，方便在 {@code tools/avatar-preview} 里离线跑对照图，
 * 也方便单元测试；取皮肤、拿像素这些副作用全在 {@link AvatarTextureResolver}。
 *
 * <p>与 GLSL 的差异只有两点：这里用 {@code double}（GLSL 是 float，实机可能有 ±1 LSB 的
 * 舍入差）；最后按帧缓冲语义把颜色夹到 0..255。
 */
public final class AvatarCompose {

	/** 输出边长（avatar_vars.glsl: AVATAR_SIZE 14）。 */
	public static final int SIZE = 14;

	// ── avatar_vars.glsl ────────────────────────────────────────────────
	private static final double BASE_H = 0.0;
	private static final double BASE_S = -0.08;
	private static final double BASE_L = -0.12;

	private static final double[] OVERLAY = {227 / 255.0, 199 / 255.0, 140 / 255.0};
	private static final double OVERLAY_ALPHA = 0.30;

	private static final double SHADOW_S = -0.12;
	private static final double SHADOW_L = -0.36;

	private static final double[] OUTLINE = {1.0, 1.0, 1.0};
	private static final double OUTLINE_ALPHA = 1.0;

	/** 皮肤里脸的左上角：(8,8) 是底层，(40,8) 是帽子层。 */
	private static final int FACE_X = 8;
	private static final int FACE_Y = 8;
	private static final int HAT_X = 40;

	private AvatarCompose() {
	}

	/**
	 * @param skin   ARGB 像素，行优先
	 * @param width  皮肤宽（64）
	 * @param height 皮肤高（64；旧的 64×32 下面会当作透明处理）
	 * @return 14×14 ARGB，行优先；完全透明的格子是 0
	 */
	public static int[] compose(int[] skin, int width, int height) {
		int[] out = new int[SIZE * SIZE];
		for (int y = 0; y < SIZE; y++) {
			for (int x = 0; x < SIZE; x++) {
				double[] rgb = headPixel(skin, width, height, sample(x), sample(y));
				if (rgb[3] < 0.1) {
					continue; // fragment shader: if (a < .1) discard
				}
				rgb = adjustHsl(new double[] {rgb[0], rgb[1], rgb[2]}, BASE_H, BASE_S, BASE_L);
				rgb = softLightSimple(rgb, OVERLAY, OVERLAY_ALPHA);
				if (y == SIZE - 1) {
					rgb = adjustHsl(rgb, 0.0, SHADOW_S, SHADOW_L);       // 底行阴影
				} else if (x == 0 || y == 0 || x == SIZE - 1 || y == SIZE - 2) {
					rgb = softLightSimple(rgb, OUTLINE, OUTLINE_ALPHA);  // 白描边 = sqrt
				}
				out[y * SIZE + x] = argb(rgb);
			}
		}
		return out;
	}

	/** entity.fsh: ivec2(round(texCoord0 * 8. - .5))，texCoord0 = (i + .5) / 14。 */
	private static int sample(int i) {
		return (int) Math.floor((i + 0.5) * 8.0 / SIZE);
	}

	/** avatarRenderHead：帽子层优先，透明处混底层；返回 {r,g,b,a}。 */
	private static double[] headPixel(int[] skin, int width, int height, int px, int py) {
		double[] hat = texel(skin, width, height, px + HAT_X, py + FACE_Y);
		if (hat[3] < 1.0) {
			double[] base = texel(skin, width, height, px + FACE_X, py + FACE_Y);
			if (base[3] > 0.1) {
				double a = hat[3];
				hat[0] = base[0] * (1.0 - a) + hat[0] * a;
				hat[1] = base[1] * (1.0 - a) + hat[1] * a;
				hat[2] = base[2] * (1.0 - a) + hat[2] * a;
				hat[3] = 1.0;
			}
		}
		if (hat[3] > 0.1 && hat[3] < 1.0) {
			hat[0] *= hat[3];
			hat[1] *= hat[3];
			hat[2] *= hat[3];
			hat[3] = 1.0;
		}
		return hat;
	}

	private static double[] texel(int[] skin, int width, int height, int x, int y) {
		if (x < 0 || y < 0 || x >= width || y >= height) {
			return new double[] {0, 0, 0, 0};
		}
		int c = skin[y * width + x];
		return new double[] {
			((c >> 16) & 0xFF) / 255.0,
			((c >> 8) & 0xFF) / 255.0,
			(c & 0xFF) / 255.0,
			((c >>> 24) & 0xFF) / 255.0
		};
	}

	// ── avatar.glsl 的数学 ──────────────────────────────────────────────

	/** avatarAdjustHueSatLight（alpha 形参在 shader 里被 mix(col, col, a) 抵消，省略）。 */
	static double[] adjustHsl(double[] col, double h, double s, double l) {
		double r = col[0];
		double g = col[1];
		double b = col[2];
		double minc = Math.min(r, Math.min(g, b));
		double maxc = Math.max(r, Math.max(g, b));
		double delta = maxc - minc;
		double value = maxc + minc;
		double lightness = value / 2.0;
		double hue = 0.0;
		double sat = 0.0;
		if (delta > 0.0) {
			double dr = (((maxc - r) / 6.0) + delta / 2.0) / delta;
			double dg = (((maxc - g) / 6.0) + delta / 2.0) / delta;
			double db = (((maxc - b) / 6.0) + delta / 2.0) / delta;
			if (maxc == r) {
				hue = db - dg;
			} else if (maxc == g) {
				hue = (1.0 / 3.0) + dr - db;
			} else {
				hue = (2.0 / 3.0) + dg - dr;
			}
			hue = fract(hue);
			sat = lightness < 0.5 ? delta / value : delta / (2.0 - value);
		}
		hue = fract(hue + h);
		col = hsl2rgb(hue, sat, lightness);
		if (delta > 0.0) {
			if (s >= 0.0) {
				double a = (s + sat) >= 1.0 ? sat : 1.0 - s;
				a = 1.0 / a - 1.0;
				col[0] += (col[0] - lightness) * a;
				col[1] += (col[1] - lightness) * a;
				col[2] += (col[2] - lightness) * a;
			} else {
				double a = s;
				col[0] = lightness + (col[0] - lightness) * (1.0 + a);
				col[1] = lightness + (col[1] - lightness) * (1.0 + a);
				col[2] = lightness + (col[2] - lightness) * (1.0 + a);
			}
		}
		if (l > 0.0) {
			col[0] = col[0] * (1.0 - l) + l;
			col[1] = col[1] * (1.0 - l) + l;
			col[2] = col[2] * (1.0 - l) + l;
		} else if (l < 0.0) {
			col[0] += col[0] * l;
			col[1] += col[1] * l;
			col[2] += col[2] * l;
		}
		return col;
	}

	/** avatarSoftLight：注意 f 是「混合色的通道值」，不是强度。 */
	static double softLight(double b, double f) {
		if (f < 0.5) {
			return 2.0 * b * f + b * b * (1.0 - 2.0 * f);
		}
		return Math.sqrt(b) * (2.0 * f - 1.0) + 2.0 * b * (1.0 - f);
	}

	/** avatarSoftLightSimple：mix(base, softLight(base, blend), alpha)。 */
	static double[] softLightSimple(double[] base, double[] blend, double alpha) {
		return new double[] {
			base[0] * (1.0 - alpha) + softLight(clamp01(base[0]), blend[0]) * alpha,
			base[1] * (1.0 - alpha) + softLight(clamp01(base[1]), blend[1]) * alpha,
			base[2] * (1.0 - alpha) + softLight(clamp01(base[2]), blend[2]) * alpha
		};
	}

	/** avatarHsl2rgb。 */
	static double[] hsl2rgb(double h, double s, double l) {
		double[] rgb = hue2rgb(h);
		double c = (1.0 - Math.abs(2.0 * l - 1.0)) * s;
		return new double[] {
			clamp01((rgb[0] - 0.5) * c + l),
			clamp01((rgb[1] - 0.5) * c + l),
			clamp01((rgb[2] - 0.5) * c + l)
		};
	}

	/** avatarHue2rgb。 */
	static double[] hue2rgb(double h) {
		h = fract(h);
		return new double[] {
			clamp01(Math.abs(h * 6.0 - 3.0) - 1.0),
			clamp01(2.0 - Math.abs(h * 6.0 - 2.0)),
			clamp01(2.0 - Math.abs(h * 6.0 - 4.0))
		};
	}

	static double fract(double v) {
		return v - Math.floor(v);
	}

	static double clamp01(double v) {
		return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
	}

	private static int argb(double[] rgb) {
		int r = (int) Math.floor(clamp01(rgb[0]) * 255.0 + 0.5);
		int g = (int) Math.floor(clamp01(rgb[1]) * 255.0 + 0.5);
		int b = (int) Math.floor(clamp01(rgb[2]) * 255.0 + 0.5);
		return 0xFF000000 | (r << 16) | (g << 8) | b;
	}
}
