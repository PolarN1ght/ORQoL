package com.orqol.api;

import net.minecraft.world.item.component.ResolvableProfile;

/**
 * 让 OR+ 能主动丢弃 / 重新请求「某个玩家的皮肤」。
 *
 * <p>MC 的 {@code PlayerSkinRenderCache} 只有私有缓存，没有对外的失效入口；领域界面翻页后部分头颅
 * 画不出来（服务端 90/90 都带了 textures，物品数据完全一致），重开界面也不恢复，说明坏的是按玩家
 * 缓存的那一份皮肤。实现见 {@code com.orqol.mixin.PlayerSkinFallbackMixin}。
 */
public interface SkinCacheAccess {
	/** 丢掉这个玩家的两份缓存项，并立刻重新请求一次。 */
	void orqol$refresh(ResolvableProfile profile);

	/**
	 * 这个玩家的皮肤缓存项**在**、但背后的纹理视图已经关闭（画出来就是空白）。
	 *
	 * <p>只报告「已经缓存且已完成解析」的条目，还没解析完的不算：那是正常加载，不是坏掉。
	 */
	boolean orqol$hasDeadTexture(ResolvableProfile profile);
}
