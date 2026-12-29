package com.orqol;

import com.orqol.blocks.OrqolBlockRegistry;
import com.orqol.client.DisplaySafety;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.command.OrqolCommand;
import com.orqol.hud.RocketHud;
import com.orqol.keys.CommandMacros;
import com.orqol.keys.LangHotkey;
import com.orqol.net.OrqolNetworking;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class OrQol implements ClientModInitializer {
	public static final String MOD_ID = "orqol";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}

	@Override
	public void onInitializeClient() {
		// 翻译模块：LF 引擎接管（词表 = LF 官方词表 + OR+ 定论）。其它功能不经过这里。
		try {
			com.orqol.lingua.LinguaPort.init(net.minecraft.client.Minecraft.getInstance().gameDirectory.toPath());
		} catch (Throwable t) {
			LOGGER.warn("[ORQoL] LF 引擎初始化异常", t);
		}
		HudElementRegistry.attachElementAfter(VanillaHudElements.HEALTH_BAR, id("rocket_hud"), new RocketHud());
		// OR Stash 移植：刷到第二阶段的刷子大图预览（画在其它 HUD 之下）。
		HudElementRegistry.addFirst(id("big_sus_item"), new com.orqol.stash.BigSusItemHud());
		com.orqol.stash.StashTooltips.register();
		// 每日连续任务（/streaks）的提交清单：物品 + 已交/需要，界面关掉后继续显示。

		HudElementRegistry.attachElementAfter(VanillaHudElements.HEALTH_BAR, id("streak_hud"),
			new com.orqol.hud.StreakHud());
		// 服务端动作系统：注册身体部件模型层（玩家头颅以外的部件客户端本来没有模型）。
		com.orqol.render.gesture.GestureModels.register();
		// 漆面兼容：资源包重载后图集里的精灵与烘焙结果都要作废。
		net.fabricmc.fabric.api.resource.ResourceManagerHelper
			.get(net.minecraft.server.packs.PackType.CLIENT_RESOURCES)
			.registerReloadListener(new net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener() {
				@Override
				public net.minecraft.resources.Identifier getFabricId() {
					return id("finish_atlas");
				}

				@Override
				public void onResourceManagerReload(
						net.minecraft.server.packs.resources.ResourceManager manager) {
					com.orqol.util.RetryGuard.onReload();
					com.orqol.lang.Lang.clearInputFailures();
					com.orqol.render.finish.ExternalShaderPipeline.reset();
					com.orqol.render.IrisProbe.reset();
					com.orqol.render.StaticItemGeometryCache.reset();
					com.orqol.render.finish.FinishTextureCache.INSTANCE.clear();
					com.orqol.render.CullingBoxes.invalidateModelBoxCache();
					com.orqol.stash.BlockPicker.reload(manager);
					com.orqol.compat.jade.JadeBlockNames.reload(manager);
					com.orqol.compat.jade.JadeEntityNames.reload(manager);
					com.orqol.compat.jade.JadeFurnitureNames.reload(manager);
					com.orqol.crafting.RecipeLookup.reload(manager);
					com.orqol.render.TokenTryOn.reload(manager);
				}
			});
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE
			.register((client, level) -> {
				com.orqol.compat.jade.JadeEntityNames.clearTargets();
				com.orqol.render.CaptureNetPreview.clear();
			});
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT
			.register((handler, client) -> {
				com.orqol.compat.jade.JadeEntityNames.clearTargets();
				com.orqol.render.CaptureNetPreview.clear();
			});
		OrqolNetworking.register();
		OrqolBlockRegistry.bootstrap();
		CustomBlockItemPredictor.bootstrap();
		OrqolCommand.register();
		CommandMacros.register();
		LangHotkey.register();
		com.orqol.keys.ProtectHotkey.register();
		ClientTickEvents.END_CLIENT_TICK.register(CommandMacros::tick);
		// 光影状态每个 tick 刷新一次，渲染热路径只读缓存（见 IrisProbe）。
		ClientTickEvents.END_CLIENT_TICK.register(client -> com.orqol.render.IrisProbe.tick());
		ClientTickEvents.END_CLIENT_TICK.register(client -> com.orqol.lang.PlayerNames.tick());
		ClientTickEvents.END_CLIENT_TICK.register(LangHotkey::tick);
		ClientTickEvents.END_CLIENT_TICK.register(CustomBlockItemPredictor::tick);
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.compat.projection.CoralCare::tick);
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.compat.projection.ProjectionStrip::tick);
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.compat.projection.PrintArea::clientTick);
		// 可选 Discord Rich Presence（需自备 Application ID；未配置时完全不连接）。
		ClientTickEvents.END_CLIENT_TICK.register(client -> com.orqol.stash.DiscordRichPresence.tick());
		// 提交清单（/streaks）：界面打开时把物品与数量抄下来，界面关掉后 HUD 继续显示。
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.client.StreakTasks::tick);
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT
			.register((handler, client) -> com.orqol.client.StreakTasks.disconnect());
		com.orqol.keys.StreakHotkey.register();
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.keys.StreakHotkey::tick);
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN
			.register((handler, sender, client) -> com.orqol.client.JackoTrades.join(client));
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT
			.register((handler, client) -> com.orqol.client.JackoTrades.disconnect());
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.client.JackoTrades::tick);
		com.orqol.keys.JackoHotkey.register();
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.keys.JackoHotkey::tick);
		com.orqol.keys.QuickHomeHotkey.register();
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.keys.QuickHomeHotkey::tick);
		ClientTickEvents.END_CLIENT_TICK.register(client -> com.orqol.gui.RequestConfirmScreen.tick());
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			com.orqol.gui.RequestConfirmScreen.clear();
			com.orqol.compat.projection.BuildPrintGather.clear();
			com.orqol.lingua.LinguaPort.clearFailures();
			com.orqol.lang.Lang.clearInputFailures();
			com.orqol.client.InteractionAlerts.disconnect();
			com.orqol.chat.ChatChannels.disconnect();
		});
		// 快速上架：点拍卖行「+」后的开窗与确认步骤（换手 → 两次 /auction 价格）。
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.client.AuctionQuickList::tick);
		com.orqol.keys.ConfigHotkey.register();
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.keys.ConfigHotkey::tick);
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.keys.ProtectHotkey::tick);
		com.orqol.crafting.RecipeLookup.register();
		// 领域界面翻页后部分头颅留白：页面（头颅集合）变化时重取这些玩家的皮肤。
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.client.SkinCacheRefresher::tick);
		ClientTickEvents.START_CLIENT_TICK.register(DisplaySafety::check);
		com.orqol.config.OrqolConfig config = com.orqol.config.OrqolConfig.get();
		LOGGER.info("[ORQoL] custom blocks: pass={} sneak={} instant={} fast={} break={}",
			config.customBlockItemPass, config.customBlockServerSneak, config.customBlockInstantPlace,
			config.customBlockFastPlace, config.customBlockBreakSmooth);

		LOGGER.info("[ORQoL] client initialised");
	}
}
