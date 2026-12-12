package com.orqol.render;

import com.orqol.OrQol;
import com.orqol.api.OrqolEntity;
import com.orqol.config.OrqolConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Diagnostic helper: when {@code backSwagPreview} is enabled, a sample item is attached to the local
 * player's back so the render layer can be inspected without waiting for the server to stream a real
 * cosmetic. The item we injected is remembered, so disabling the preview removes exactly that item
 * and never touches a real one from the server.
 */
@Environment(EnvType.CLIENT)
public final class BackSwagPreview {
	private static ItemStack injected;

	private BackSwagPreview() {
	}

	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		if (player == null) {
			injected = null;
			return;
		}
		OrqolEntity holder = (OrqolEntity) player;
		if (OrqolConfig.get().backSwagPreview) {
			if (holder.orqol$getBackItem() == null && injected == null) {
				injected = new ItemStack(Items.CHEST);
				holder.orqol$setBackItem(injected);
				OrQol.LOGGER.info("[ORQoL] back swag preview: a chest was attached to the local player");
			}
		} else if (injected != null) {
			if (holder.orqol$getBackItem() == injected) {
				holder.orqol$setBackItem(null);
			}
			injected = null;
			OrQol.LOGGER.info("[ORQoL] back swag preview disabled");
		}
	}
}
