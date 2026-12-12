package com.orqol.client;

import com.orqol.api.SkinCacheAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.ArrayList;
import java.util.List;

/**
 * Refreshes the player-skin cache whenever a container page changes.
 *
 * <p>Origin Realms' realm browser is a chest GUI whose 18 cells hold {@code player_head} items with
 * {@code custom_model_data=14}. Paging loads a hundred distinct skins; after that, cells that used to
 * show a face render blank and stay blank even after closing and reopening the screen, while the items
 * themselves still carry a complete {@code profile} with a {@code textures} property (confirmed in the
 * log: 90 of 90 heads had {@code textures=1}). So the broken thing is the per-player skin entry, not
 * the item: nothing resolves it again because the cache still holds it.
 *
 * <p>The user-visible rule is therefore simple - when the set of heads on screen changes, throw those
 * players' cache entries away and request them again. That costs one re-resolve per page turn and
 * nothing at all while a page sits still.
 */
public final class SkinCacheRefresher {
	/** Profiles currently on screen, by id, used to notice a page turn. */
	private static String lastPage = "";
	private static long lastLog;
	private static int logCount;

	private SkinCacheRefresher() {
	}

	public static void tick(Minecraft minecraft) {
		if (!com.orqol.config.OrqolConfig.get().skinCacheRepair) {
			// 默认关闭（见 OrqolConfig.skinCacheRepair）：这段翻页刷新怀疑是头像消失的触发点。
			return;
		}
		Screen screen = minecraft.gui.screen();
		if (!(screen instanceof AbstractContainerScreen<?> container)) {
			lastPage = "";
			return;
		}
		List<ItemStack> heads = new ArrayList<>();
		StringBuilder signature = new StringBuilder();
		for (var slot : container.getMenu().slots) {
			ItemStack stack = slot.getItem();
			if (stack.isEmpty() || stack.get(DataComponents.PROFILE) == null) {
				continue;
			}
			if (!stack.is(net.minecraft.world.item.Items.PLAYER_HEAD)) {
				continue;
			}
			heads.add(stack);
			ResolvableProfile profile = stack.get(DataComponents.PROFILE);
			signature.append(profile.name().orElse("?")).append(',');
		}
		if (heads.isEmpty()) {
			lastPage = "";
			return;
		}
		String page = signature.toString();
		if (page.equals(lastPage)) {
			return;
		}
		lastPage = page;
		if (!(minecraft.playerSkinRenderCache() instanceof SkinCacheAccess access)) {
			return;
		}
		int dead = 0;
		for (ItemStack stack : heads) {
			ResolvableProfile profile = stack.get(DataComponents.PROFILE);
			// 只修「确实已经坏掉」的那几条：条目在、纹理视图已关闭。还在解析中的不算，也绝不为了
			// 保险起见把整页缓存丢掉重来（那会让每翻一页都重新拉 18 个皮肤）。
			if (access.orqol$hasDeadTexture(profile)) {
				access.orqol$refresh(profile);
				dead++;
			}
		}
		long now = System.currentTimeMillis();
		if (now - lastLog > 2000L && logCount < 40) {
			lastLog = now;
			logCount++;
			com.orqol.OrQol.LOGGER.info(
				"[ORQoL] container page heads={} dead_skin_views={}", heads.size(), dead);
		}
	}
}
