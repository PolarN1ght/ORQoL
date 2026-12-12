package com.orqol.render.avatar;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.PlayerSkinRenderCache;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 服务器下发的 {@code player_head}（带 {@code minecraft:profile}）→ 64×64 皮肤 → 14×14 OR 头像。
 *
 * <p>服务端并不下发头像贴图：它只给 profile（名字/UUID/properties），贴图是客户端按
 * {@code properties.textures} 里的 URL 自己下载的。所以这里不解析 base64、不联网，
 * 直接走原版已经解析好的 {@link PlayerSkin}：
 *
 * <pre>{@code
 * int[] avatar = AvatarTextureResolver.resolve(stack);
 * // avatar 为 14×14 ARGB；null 表示解析失败（调用方退回默认头像/物品渲染）
 * }</pre>
 *
 * <p>像素读取顺序：{@link DynamicTexture}（运行时下载的皮肤）→ 资源包里的普通 PNG
 * （默认 Steve/Alex 这类）。这两条路和 {@code StoneTextureCache#pixelsOf} 一致。
 *
 * <p>缓存按「名字 + UUID」做键；翻页/换人后 14×14 是纯数据，不需要像 GPU 纹理那样回收，
 * 但换肤或服务端重新解析时要 {@link #invalidate(ResolvableProfile)}。
 */
public final class AvatarTextureResolver {

	/** 解析失败时用的官方默认皮肤（1.21 的 wide/steve）。 */
	private static final Identifier DEFAULT_SKIN =
		Identifier.fromNamespaceAndPath("minecraft", "textures/entity/player/wide/steve.png");

	private static final Map<String, int[]> CACHE = new HashMap<>();

	private AvatarTextureResolver() {
	}

	/** 从物品取 profile 并合成；不是带 profile 的头颅时返回 null。 */
	public static int[] resolve(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return null;
		}
		ResolvableProfile profile = stack.get(DataComponents.PROFILE);
		return profile == null ? null : resolve(profile);
	}

	/** profile → 14×14 ARGB；解析失败返回 null（不缓存失败，下次还能再试）。 */
	public static int[] resolve(ResolvableProfile profile) {
		if (profile == null) {
			return null;
		}
		String key = key(profile);
		int[] cached = CACHE.get(key);
		if (cached != null) {
			return cached;
		}
		int[] composed = composeOf(profile);
		if (composed != null) {
			CACHE.put(key, composed);
		}
		return composed;
	}

	/** 给别处复用的皮肤解析（拿不到时退回默认皮肤）。 */
	public static PlayerSkin skin(ResolvableProfile profile) {
		try {
			// 先按玩家名查在线玩家表（本服在线玩家一定拿得到真实皮肤）。
			String name = profile == null ? "" : profile.name().orElse("");
			var connection = Minecraft.getInstance().getConnection();
			if (connection != null && !name.isEmpty()) {
				var info = connection.getPlayerInfo(name);
				if (info != null && info.getSkin() != null && info.getSkin().body() != null) {
					return info.getSkin();
				}
			}
			PlayerSkinRenderCache cache = Minecraft.getInstance().playerSkinRenderCache();
			if (cache != null && profile != null) {
				Supplier<PlayerSkinRenderCache.RenderInfo> lookup = cache.createLookup(profile);
				PlayerSkinRenderCache.RenderInfo info = lookup.get();
				if (info != null && info.playerSkin() != null && info.playerSkin().body() != null) {
					return info.playerSkin();
				}
			}
		} catch (Throwable ignored) {
			// 未登录/离线/连接已关闭：走默认皮肤。
		}
		return null;
	}

	/** 失效某个 profile（换肤、重新登录、服务端重发时调用）。 */
	public static void invalidate(ResolvableProfile profile) {
		if (profile != null) {
			CACHE.remove(key(profile));
		}
	}

	public static void invalidateAll() {
		CACHE.clear();
	}

	// ── 内部 ────────────────────────────────────────────────────────────

	private static int[] composeOf(ResolvableProfile profile) {
		Identifier texture = DEFAULT_SKIN;
		try {
			PlayerSkin skin = skin(profile);
			if (skin != null && skin.body() != null) {
				texture = skin.body().texturePath();
			}
			NativeImage image = pixels(texture);
			if (image == null) {
				return null;
			}
			try {
				System.out.println("[ORQoL] avatar 使用皮肤纹理: " + texture + " " + image.getWidth() + "x" + image.getHeight());
			return AvatarCompose.compose(readArgb(image), image.getWidth(), image.getHeight());
			} finally {
				if (!(Minecraft.getInstance().getTextureManager().getTexture(texture) instanceof DynamicTexture)) {
					image.close(); // 自己 new 出来的 NativeImage 要还；动态贴图的那份不能关
				}
			}
		} catch (Throwable ignored) {
			return null;
		}
	}

	/**
	 * 取皮肤像素：运行时皮肤是 {@link DynamicTexture}，直接读；默认皮肤是资源包 PNG，走
	 * ResourceManager。返回 null 表示拿不到（调用方退回物品渲染）。
	 */
	private static NativeImage pixels(Identifier texture) {
		try {
			AbstractTexture abstractTexture = Minecraft.getInstance().getTextureManager().getTexture(texture);
			if (abstractTexture instanceof DynamicTexture dynamic) {
				NativeImage image = dynamic.getPixels();
				if (image != null) {
					return image;
				}
			}
		} catch (Throwable ignored) {
			// 纹理还没注册，继续走资源包。
		}
		try {
			var stack = Minecraft.getInstance().getResourceManager().getResourceStack(texture);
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

	/** NativeImage 是 ABGR（R 在最低字节），转成 ARGB 给 {@link AvatarCompose}。 */
	private static int[] readArgb(NativeImage image) {
		int width = image.getWidth();
		int height = image.getHeight();
		int[] argb = new int[width * height];
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				// 26.3 的 NativeImage.getPixel 已是 ARGB（0xAARRGGBB），再做 R/B 交换会把金发/紫装洗成蓝灰。
				argb[y * width + x] = image.getPixel(x, y);
			}
		}
		return argb;
	}

	private static String key(ResolvableProfile profile) {
		return profile.name().orElse("");
	}
}
