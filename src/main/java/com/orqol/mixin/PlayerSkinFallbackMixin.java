package com.orqol.mixin;

import com.google.common.cache.LoadingCache;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.PlayerSkinRenderCache;
import net.minecraft.world.item.component.ResolvableProfile;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps a player head from turning into an empty square once its cached skin texture has died.
 *
 * <p>Origin Realms' realm browser shows 18 <em>different</em> players per page; paging through a few
 * pages pushes a hundred distinct skins through vanilla's {@link PlayerSkinRenderCache}. That cache is
 * a plain Guava cache ({@code expireAfterAccess} 5 minutes, no size limit) whose entries hold a
 * {@link RenderInfo} with a {@link GpuTextureView}; when the texture pool recycles the underlying
 * GPU texture, the cached entry survives but its view is closed, so the skull renderer draws nothing -
 * the cell is blank and, because the entry is still cached, it never re-resolves. Reproduced in game:
 * page 1 renders fully, after paging to 5-6 and coming back some cells stay blank forever.
 *
 * <p>The repair is deliberately narrow: validate the view, drop the two cache entries for that
 * profile so the next frame resolves again, and hand back the default-skin entry for this frame so the
 * cell shows Steve instead of a hole. Nothing here creates or replaces a texture, and the server
 * pack's shader injection is untouched.
 */
@Mixin(PlayerSkinRenderCache.class)
public abstract class PlayerSkinFallbackMixin implements com.orqol.api.SkinCacheAccess {
	@Shadow
	@Final
	private LoadingCache<ResolvableProfile, CompletableFuture<Optional<PlayerSkinRenderCache.RenderInfo>>> renderInfoCache;

	@Shadow
	@Final
	private LoadingCache<ResolvableProfile, PlayerSkinRenderCache.RenderInfo> defaultSkinCache;

	/** One line per profile, at most this many, so a 18-cell page cannot flood the log. */
	private static final java.util.Set<String> REPORTED = ConcurrentHashMap.newKeySet();
	private static final int REPORT_LIMIT = 20;

	@org.spongepowered.asm.mixin.Unique
	private final com.orqol.util.RetryGuard<ResolvableProfile> orqol$skinFailures = new com.orqol.util.RetryGuard<>(2048);

	@Inject(method = "getOrDefault", at = @At("RETURN"), cancellable = true)
	private void orqol$replaceDeadSkin(ResolvableProfile profile,
			CallbackInfoReturnable<PlayerSkinRenderCache.RenderInfo> cir) {
		if (!com.orqol.config.OrqolConfig.get().skinCacheRepair) {
			// 尊重用户手动关闭皮肤修复。
			return;
		}
		PlayerSkinRenderCache.RenderInfo info = cir.getReturnValue();
		if (info == null || profile == null) return;
		if (!orqol$isDead(info)) {
			// A temporary default skin during an async load is not a successful repair.
			if (!orqol$skinFailures.empty() && defaultSkinCache.getIfPresent(profile) != info)
				orqol$skinFailures.success(profile);
			return;
		}
		boolean shaders = com.orqol.render.finish.ExternalShaderPipeline.activeOr(false);
		if (orqol$skinFailures.blocked(profile)) {
			if (!shaders) {
				var cached = defaultSkinCache.getIfPresent(profile);
				if (cached != null && !orqol$isDead(cached)) cir.setReturnValue(cached);
			}
			return;
		}
		orqol$skinFailures.fail(profile);
		renderInfoCache.invalidate(profile);
		defaultSkinCache.invalidate(profile);
		// Under Iris never replace a named statue with a default skin.
		if (shaders) return;
		PlayerSkinRenderCache.RenderInfo fallback;
		try {
			fallback = defaultSkinCache.getUnchecked(profile);
		} catch (Throwable t) {
			return;
		}
		if (fallback == null || orqol$isDead(fallback)) {
			return;
		}
		String who = profile.name().orElse("<unnamed>");
		if (REPORTED.size() < REPORT_LIMIT && REPORTED.add(who)) {
			com.orqol.OrQol.LOGGER.info(
				"[ORQoL] dead skin texture for {} - dropped from cache, using default skin this frame",
				who);
		}
		cir.setReturnValue(fallback);
	}

	private static boolean orqol$isDead(PlayerSkinRenderCache.RenderInfo info) {		GpuTextureView view;
		try {
			view = info.textureView();
		} catch (Throwable t) {
			return true;
		}
		return view == null || view.isClosed();
	}

	@Override
	public boolean orqol$hasDeadTexture(ResolvableProfile profile) {
		if (profile == null) {
			return false;
		}
		try {
			var future = renderInfoCache.getIfPresent(profile);
			var optional = future == null ? null : future.getNow(null);
			if (optional != null && optional.isPresent()) {
				return orqol$isDead(optional.get());
			}
			var fallback = defaultSkinCache.getIfPresent(profile);
			return fallback != null && orqol$isDead(fallback);
		} catch (Throwable t) {
			return false;
		}
	}

	/**
	 * 翻页时主动刷新：丢掉这个玩家的两份缓存项，并立刻重新请求一次皮肤。
	 *
	 * <p>领域界面翻页后部分格子留白，重开界面也不恢复，说明坏的是「按玩家缓存的那一份」。所以
	 * 光丢缓存不够，还要重新发起一次解析，让下一帧拿到新的 RenderInfo。
	 */
	@Override
	public void orqol$refresh(ResolvableProfile profile) {
		if (profile == null || !com.orqol.config.OrqolConfig.get().skinCacheRepair) {
			return;
		}
		if (orqol$skinFailures.blocked(profile)) return;
		orqol$skinFailures.fail(profile);
		renderInfoCache.invalidate(profile);
		defaultSkinCache.invalidate(profile);
		try {
			((PlayerSkinRenderCache) (Object) this).lookup(profile);
		} catch (Throwable ignored) {
			// 解析失败就这一帧不画，下一轮刷新会再试
		}
	}
}
