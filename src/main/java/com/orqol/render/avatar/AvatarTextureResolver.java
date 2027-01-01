package com.orqol.render.avatar;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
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
 * <p>先查原版当前的皮肤，再按 profile 和纹理复用合成结果。玩家名不代表皮肤已经加载。
 */
public final class AvatarTextureResolver {

	private record Avatar(Identifier texture, int[] pixels) {}
	private static final Map<ResolvableProfile, Avatar> CACHE = new LinkedHashMap<>(16, 0.75F, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<ResolvableProfile, Avatar> eldest) {
			return size() > 128;
		}
	};

	private AvatarTextureResolver() {
	}

	/** 一张邀请持有一次查询。原版的临时默认皮肤可显示，但不能让它结束查询。 */
	public static final class Lookup {
		private final Supplier<PlayerSkin> source;
		private final Function<Identifier, int[]> compose;
		private final ResolvableProfile profile;
		private long retryAt;
		private int[] pixels;

		public Lookup(ResolvableProfile profile) {
			this(profile, () -> skin(profile), AvatarTextureResolver::composeOf);
		}

		Lookup(ResolvableProfile profile, Supplier<PlayerSkin> source, Function<Identifier, int[]> compose) {
			this.profile = profile;
			this.source = source;
			this.compose = compose;
		}

		public int[] pixels(long now) {
			if (now < retryAt) return pixels;
			retryAt = now + 250;
			PlayerSkin skin = source.get();
			if (skin == null) return pixels;
			int[] result = resolve(profile, skin.body().texturePath(), compose);
			if (result != null) {
				pixels = result;
				if (skin.body() instanceof ClientAsset.DownloadedTexture) retryAt = Long.MAX_VALUE;
			}
			return pixels;
		}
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
		PlayerSkin skin = skin(profile);
		return skin == null ? null : resolve(profile, skin.body().texturePath(), AvatarTextureResolver::composeOf);
	}

	private static int[] resolve(ResolvableProfile profile, Identifier texture, Function<Identifier, int[]> compose) {
		Avatar cached = CACHE.get(profile);
		if (cached != null && cached.texture.equals(texture)) return cached.pixels;
		int[] pixels = compose.apply(texture);
		if (pixels != null) CACHE.put(profile, new Avatar(texture, pixels));
		return pixels;
	}

	/** 在线玩家沿用原版的皮肤校验。跨区玩家只取已完成的结果，不把临时离线 UUID 当作本人。 */
	public static PlayerSkin skin(ResolvableProfile profile) {
		if (profile == null) return null;
		try {
			Minecraft mc = Minecraft.getInstance();
			String name = profile.name().orElse("");
			var connection = mc.getConnection();
			if (connection != null && !name.isEmpty()) {
				var info = connection.getPlayerInfoIgnoreCase(name);
				if (info != null) {
					PlayerSkin current = info.getSkin();
					// 首次 getSkin 会启动下载。等待时先显示首字母，避免为占位图读 PNG、合成头像。
					if (current.body() instanceof ClientAsset.ResourceTexture
							&& !mc.getSkinManager().get(info.getProfile()).isDone()) return null;
					return current;
				}
			}
			var result = mc.playerSkinRenderCache().lookup(profile).getNow(null);
			return result == null || result.isEmpty() ? null : result.get().playerSkin();
		} catch (RuntimeException ignored) {
			return null;
		}
	}

	/** 失效某个 profile（换肤、重新登录、服务端重发时调用）。 */
	public static void invalidate(ResolvableProfile profile) {
		if (profile != null) {
			CACHE.remove(profile);
		}
	}

	public static void invalidateAll() {
		CACHE.clear();
	}

	// ── 内部 ────────────────────────────────────────────────────────────

	private static int[] composeOf(Identifier texture) {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc.getTextureManager().getTexture(texture) instanceof DynamicTexture dynamic) {
				NativeImage image = dynamic.getPixels(); // 由原版持有，不能关闭
				return image == null || image.isClosed() ? null : compose(image);
			}
			try (var stream = mc.getResourceManager().open(texture); var image = NativeImage.read(stream)) {
				return compose(image);
			}
		} catch (IOException | RuntimeException ignored) {
			return null;
		}
	}

	private static int[] compose(NativeImage image) {
		// 26.3 的 getPixels() 已返回 ARGB，不再交换红蓝通道。
		return AvatarCompose.compose(image.getPixels(), image.getWidth(), image.getHeight());
	}
}
