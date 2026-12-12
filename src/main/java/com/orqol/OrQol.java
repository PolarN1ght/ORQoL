package com.orqol;

import com.orqol.blocks.OrqolBlockRegistry;
import com.orqol.client.DisplaySafety;
import com.orqol.client.BlockPlacePredictor;
import com.orqol.client.BreakFlickerFilter;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.client.TooltipScanner;
import com.orqol.command.OrqolCommand;
import com.orqol.hud.RocketHud;
import com.orqol.keys.CommandMacros;
import com.orqol.keys.LangHotkey;
import com.orqol.keys.TextHotkeys;
import com.orqol.net.OrqolNetworking;
import com.orqol.render.BackSwagPreview;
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
					com.orqol.render.finish.FinishTextureCache.INSTANCE.clear();
				}
			});
		OrqolNetworking.register();
		OrqolBlockRegistry.bootstrap();
		CustomBlockItemPredictor.bootstrap();
		OrqolCommand.register();
		CommandMacros.register();
		LangHotkey.register();
		com.orqol.keys.ProtectHotkey.register();
		TextHotkeys.register();
		// Diagnostic preview for the back swag layer; inert unless enabled through /orqol.
		ClientTickEvents.END_CLIENT_TICK.register(BackSwagPreview::tick);
		ClientTickEvents.END_CLIENT_TICK.register(CommandMacros::tick);
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.music.MusicImport::tick);
		ClientTickEvents.END_CLIENT_TICK.register(client -> com.orqol.Prof.tickReport());
		// 光影状态每个 tick 刷新一次，渲染热路径只读缓存（见 IrisProbe）。
		ClientTickEvents.END_CLIENT_TICK.register(client -> com.orqol.render.IrisProbe.tick());
		ClientTickEvents.END_CLIENT_TICK.register(client -> com.orqol.lang.PlayerNames.tick());
		ClientTickEvents.END_CLIENT_TICK.register(LangHotkey::tick);
		ClientTickEvents.END_CLIENT_TICK.register(TextHotkeys::tick);
		ClientTickEvents.END_CLIENT_TICK.register(BlockPlacePredictor::tick);
		ClientTickEvents.END_CLIENT_TICK.register(CustomBlockItemPredictor::tick);
		ClientTickEvents.END_CLIENT_TICK.register(TooltipScanner::tick);
		// 提交清单（/streaks）：界面打开时把物品与数量抄下来，界面关掉后 HUD 继续显示。
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.client.StreakTasks::tick);
		com.orqol.keys.StreakHotkey.register();
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.keys.StreakHotkey::tick);
		ClientTickEvents.END_CLIENT_TICK.register(client -> com.orqol.gui.RequestConfirmScreen.tick());
		// 快速上架：点拍卖行「+」后的开窗与确认步骤（换手 → 两次 /auction 价格）。
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.client.AuctionQuickList::tick);
		com.orqol.keys.ConfigHotkey.register();
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.keys.ConfigHotkey::tick);
		com.orqol.keys.MusicMenuHotkey.register();
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.keys.MusicMenuHotkey::tick);
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.keys.ProtectHotkey::tick);
		// Container contents arrive a moment after the screen opens; the delayed dump is what
		// records them (see DialogDump).
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.client.DialogDump::tick);
		// 领域界面翻页后部分头颅留白：页面（头颅集合）变化时重取这些玩家的皮肤。
		ClientTickEvents.END_CLIENT_TICK.register(com.orqol.client.SkinCacheRefresher::tick);
		ClientTickEvents.START_CLIENT_TICK.register(DisplaySafety::check);
		// 退出游戏时也把采集到的文本落盘，和断开连接那条路一起保证 harvest 永远是最新的。
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING
			.register(client -> com.orqol.lang.Lang.dumpHarvest());
		com.orqol.config.OrqolConfig config = com.orqol.config.OrqolConfig.get();
		LOGGER.info("[ORQoL] custom blocks: pass={} sneak={} instant={} fast={} break={}",
			config.customBlockItemPass, config.customBlockServerSneak, config.customBlockInstantPlace,
			config.customBlockFastPlace, config.customBlockBreakSmooth);
		// 渲染层各通道的最终开关：配置缺键/被手改过时，看这一行就能确认是否真的生效
		// （2026-12-08 踩过：新增开关在旧 orqol.json 里缺失 → Gson 给 false，功能静默失效）。
		LOGGER.info("[ORQoL] overlays: bossBar={} toast={} worldTooltip={} sign={} containerTitle={}"
				+ " nameProtection={} largeGlyphs={} lang={}",
			config.bossBarOverlay, config.toastOverlay, config.worldTooltipOverlay,
			config.signTranslate, config.containerTitleOverlay, config.nameProtection,
			config.largeGlyphs, config.langEnabled);
		try { com.orqol.client.StreakTasks.load(); } catch (Throwable ignored) { }

		LOGGER.info("[ORQoL] client initialised");
		try { com.orqol.lang.ChatAi.networkSelfTest(); } catch (Throwable ignored) { }	}
}


