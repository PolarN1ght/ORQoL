package com.orqol.command;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.orqol.blocks.OrqolBlockRegistry;
import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import com.orqol.hud.RocketBootsData;
import com.orqol.keys.CommandMacros;
import com.orqol.net.OrqolNetworking;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

/**
 * Client side {@code /orqol} command: shows diagnostic state and lets the player nudge the rocket
 * HUD without editing the config file by hand.
 */
@Environment(EnvType.CLIENT)
public final class OrqolCommand {
	private OrqolCommand() {
	}

	public static void register() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(build()));
	}

	static LiteralArgumentBuilder<FabricClientCommandSource> build() {
		LiteralArgumentBuilder<FabricClientCommandSource> root = LiteralArgumentBuilder.literal("orqol");

		root.executes(OrqolCommand::help);
		root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("help")
			.executes(OrqolCommand::help));

		root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("info")
			.executes(OrqolCommand::info));


		LiteralArgumentBuilder<FabricClientCommandSource> config = LiteralArgumentBuilder.literal("config");
		config.executes(context -> {
			Minecraft client = Minecraft.getInstance();
			if (client != null && client.gui != null) {
				client.gui.setScreen(new com.orqol.client.OrqolConfigScreen());
			}
			return 1;
		});
		root.then(config);
		root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("cosmetics")
			.executes(context -> com.orqol.stash.WardrobeSync.start(Minecraft.getInstance())));

		LiteralArgumentBuilder<FabricClientCommandSource> chatai = LiteralArgumentBuilder.literal("chatai");
		chatai.executes(OrqolCommand::chatAiStatus);
		chatai.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("key")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("value", StringArgumentType.greedyString())
				.executes(OrqolCommand::setChatAiKey)));
		chatai.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("endpoint")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("value", StringArgumentType.greedyString())
				.executes(OrqolCommand::setChatAiEndpoint)));
		chatai.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("model")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("value", StringArgumentType.greedyString())
				.executes(OrqolCommand::setChatAiModel)));
		root.then(chatai);

		LiteralArgumentBuilder<FabricClientCommandSource> hud = LiteralArgumentBuilder.literal("hud");
		hud.executes(OrqolCommand::hudStatus);
		hud.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setEnabled(context, true)));
		hud.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setEnabled(context, false)));
		hud.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("reset")
			.executes(OrqolCommand::resetOffset));
		hud.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("offset")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("rows", IntegerArgumentType.integer(-10, 10))
				.then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("pixels", IntegerArgumentType.integer(-200, 200))
					.executes(OrqolCommand::setOffset))));
		root.then(hud);

		// 每日连续任务（/streak）的提交清单 HUD。
		LiteralArgumentBuilder<FabricClientCommandSource> streak =
			LiteralArgumentBuilder.literal("streak");
		streak.executes(OrqolCommand::streakStatus);
		streak.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setStreakHud(context, true)));
		streak.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setStreakHud(context, false)));
		streak.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("reset")
			.executes(OrqolCommand::resetStreakHud));
		streak.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("offset")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("x",
					IntegerArgumentType.integer(-1, 4000))
				.then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("y",
						IntegerArgumentType.integer(-100, 2000))
					.executes(OrqolCommand::setStreakOffset))));
		root.then(streak);


		LiteralArgumentBuilder<FabricClientCommandSource> macro = LiteralArgumentBuilder.literal("macro");
		macro.executes(OrqolCommand::macroStatus);
		macro.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("list")
			.executes(OrqolCommand::macroStatus));
		macro.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setMacros(context, true)));
		macro.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setMacros(context, false)));
		macro.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("set")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("name",
					com.mojang.brigadier.arguments.StringArgumentType.word())
				.suggests((context, builder) -> {
					CommandMacros.defaults().keySet().forEach(builder::suggest);
					return builder.buildFuture();
				})
				.then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("command",
						com.mojang.brigadier.arguments.StringArgumentType.greedyString())
					.executes(OrqolCommand::setMacro))));
		root.then(macro);

		LiteralArgumentBuilder<FabricClientCommandSource> cull = LiteralArgumentBuilder.literal("cull");
		cull.executes(OrqolCommand::cullStatus);
		cull.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setCulling(context, true)));
		cull.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setCulling(context, false)));
		root.then(cull);

		LiteralArgumentBuilder<FabricClientCommandSource> safe = LiteralArgumentBuilder.literal("safe");
		safe.executes(OrqolCommand::safeStatus);
		safe.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setSafeMode(context, true)));
		safe.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setSafeMode(context, false)));
		root.then(safe);

		LiteralArgumentBuilder<FabricClientCommandSource> skins = LiteralArgumentBuilder.literal("skins");
		skins.executes(OrqolCommand::skinStatus);
		skins.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setSkinRepair(context, true)));
		skins.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setSkinRepair(context, false)));
		root.then(skins);

		LiteralArgumentBuilder<FabricClientCommandSource> statue = LiteralArgumentBuilder.literal("statue");
		statue.executes(OrqolCommand::statueStatus);
		statue.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setStatueFix(context, true)));
		statue.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setStatueFix(context, false)));
		root.then(statue);


		LiteralArgumentBuilder<FabricClientCommandSource> interact = LiteralArgumentBuilder.literal("interact");
		interact.executes(OrqolCommand::interactStatus);
		interact.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setInteract(context, true)));
		interact.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setInteract(context, false)));
		interact.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("hands")
			.executes(OrqolCommand::interactStatus)
			.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
				.executes(context -> setSmartHands(context, true)))
			.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
				.executes(context -> setSmartHands(context, false))));
		interact.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("instant")
			.executes(context -> setInstantPlace(context, !OrqolConfig.get().customBlockInstantPlace))
			.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
				.executes(context -> setInstantPlace(context, true)))
			.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
				.executes(context -> setInstantPlace(context, false))));
		interact.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("fast")
			.executes(context -> setFastPlace(context, !OrqolConfig.get().customBlockFastPlace))
			.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
				.executes(context -> setFastPlace(context, true)))
			.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
				.executes(context -> setFastPlace(context, false))));
		interact.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("smooth")
			.executes(context -> setBreakSmooth(context, !OrqolConfig.get().customBlockBreakSmooth))
			.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
				.executes(context -> setBreakSmooth(context, true)))
			.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
				.executes(context -> setBreakSmooth(context, false))));
		interact.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("sneak")
			.executes(OrqolCommand::interactStatus)
			.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
				.executes(context -> setSneak(context, true)))
			.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
				.executes(context -> setSneak(context, false))));
		// Read-only view of the learned table, available in the release build as well: learning is
		// automatic, so this is how a player checks what has been learned so far.
		interact.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("learned")
			.executes(OrqolCommand::blockStates));
		root.then(interact);

		LiteralArgumentBuilder<FabricClientCommandSource> tint = LiteralArgumentBuilder.literal("tint");
		tint.executes(OrqolCommand::tintStatus);
		tint.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setTint(context, true)));
		tint.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setTint(context, false)));
		root.then(tint);

		// 漆面兼容（光影下的 finish）：对照用开关。开光影时同一件物品会走「漆面烘焙图集」这条
		// 自建管线，关掉它就回到服务端原生贴图，方便 A/B 判断画质差异（例如贴图发糊）来自哪条路径。
		LiteralArgumentBuilder<FabricClientCommandSource> finish =
			LiteralArgumentBuilder.literal("finish");
		finish.executes(OrqolCommand::finishStatus);
		finish.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setFinish(context, true)));
		finish.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setFinish(context, false)));
		root.then(finish);

		// 服务端动作（手势）身体部件的微调
		LiteralArgumentBuilder<FabricClientCommandSource> gesture =
			LiteralArgumentBuilder.literal("gesture");
		gesture.executes(OrqolCommand::gestureStatus);
		gesture.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("offset")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("x",
					DoubleArgumentType.doubleArg(-5.0, 5.0))
				.then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("y",
						DoubleArgumentType.doubleArg(-5.0, 5.0))
					.then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("z",
							DoubleArgumentType.doubleArg(-5.0, 5.0))
						.executes(OrqolCommand::setGestureOffset)))));
		gesture.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("scale")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("value",
					DoubleArgumentType.doubleArg(0.25, 4.0))
				.executes(OrqolCommand::setGestureScale)));
		gesture.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("reset")
			.executes(OrqolCommand::resetGesture));
		root.then(gesture);


		LiteralArgumentBuilder<FabricClientCommandSource> lang = LiteralArgumentBuilder.literal("lang");
		lang.executes(OrqolCommand::langStatus);
		lang.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setLang(context, true)));
		lang.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setLang(context, false)));
		lang.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("reload")
			.executes(OrqolCommand::reloadLang));
		lang.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("toggle")
			.executes(OrqolCommand::langToggle));
		root.then(lang);

		// 考古保护：拿铲子时禁止挖可疑沙砾/沙子及其下方方块。
		LiteralArgumentBuilder<FabricClientCommandSource> protect = LiteralArgumentBuilder.literal("protect");
		protect.executes(OrqolCommand::protectStatus);
		protect.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setProtect(context, true)));
		protect.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setProtect(context, false)));
		root.then(protect);


		// 刷子大图预览的位置 / 缩放（OR Stash 的 BigSusItem 设置）。
		LiteralArgumentBuilder<FabricClientCommandSource> brush =
			LiteralArgumentBuilder.literal("brush");
		brush.executes(OrqolCommand::brushStatus);
		brush.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setBrushPreview(context, true)));
		brush.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setBrushPreview(context, false)));
		brush.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("scale")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("value",
					DoubleArgumentType.doubleArg(0.0, 10.0))
				.executes(OrqolCommand::setBrushScale)));
		brush.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("pos")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("value",
					StringArgumentType.word())
				.executes(OrqolCommand::setBrushPosition)));
		root.then(brush);

		// 可选 Discord Rich Presence：使用玩家自己的 Discord Application ID。
		LiteralArgumentBuilder<FabricClientCommandSource> discord =
			LiteralArgumentBuilder.literal("discord");
		discord.executes(OrqolCommand::discordStatus);
		discord.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setDiscord(context, true)));
		discord.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setDiscord(context, false)));
		discord.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("appid")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("id",
					StringArgumentType.word())
				.executes(OrqolCommand::setDiscordAppId)));
		root.then(discord);


		return root;
	}


	private static int help(CommandContext<FabricClientCommandSource> context) {
		String[] lines = {
			"[ORQoL] 可用命令（/orqol <子命令>）：",
			"help — 显示这份帮助",
			"info — 查看服务器、汉化和 HUD 状态",
			"config — 打开 OR+ 设置和翻译接口",
			"cosmetics — 打开衣橱并同步四类饰品的拥有状态（Esc 停止）",
			"lang on|off|toggle|reload — 汉化开关 / 重载词典（热键 P）",
			"protect on|off — 可疑方块（考古）防护开关（热键默认未绑定）",
			"hud on|off|offset|reset — 火箭 HUD 显示与位置调整",
			"streak on|off|reset|offset — 每日獾提交材料清单 HUD（热键 Z）",
			"discord on|off|appid <id> — 可选 Discord Rich Presence（Application ID 由你自己创建）",
			"brush on|off|scale <0-10>|pos <left|crosshair|right> — 刷子大图预览开关 / 缩放 / 位置",
			"macro list|on|off|set — 快捷命令宏（默认 N 导航 / G 动作菜单）",
			"interact on|off|hands|instant|fast|smooth|sneak|learned — 音符盒方块右键交互的兼容处理",
			"cull on|off — 隐藏被遮挡方块面的剔除优化",
			"safe on|off — 安全模式（出问题时关掉实验性注入）",
			"skins on|off — 玩家头像皮肤缓存修复",
			"statue on|off — 光影下命名雕像修复（位置 + 石灰材质）",
			"tint on|off — 主城展示方块免染色",
			"finish on|off — 炫彩相关显示兼容",
			"gesture offset|scale|reset — 手势渲染的位置与缩放微调",
		};
		for (String line : lines) {
			context.getSource().sendFeedback(Component.literal(line));
		}
		return 1;
	}


	private static int brushStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal(
			"[ORQoL] 刷子大图预览: " + (config.bigSusItem ? "开启" : "关闭")
				+ "，缩放 " + config.bigSusItemScale + "，位置 " + config.bigSusItemPosition));
		context.getSource().sendFeedback(Component.literal(
			"  /orqol brush on|off|scale <0-10>|pos <left|crosshair|right>"));
		return 1;
	}

	private static int setBrushPreview(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.bigSusItem = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal(
			"[ORQoL] 刷子大图预览已" + (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int setBrushScale(CommandContext<FabricClientCommandSource> context) {
		double value = DoubleArgumentType.getDouble(context, "value");
		OrqolConfig config = OrqolConfig.get();
		config.bigSusItemScale = value;
		config.save();
		context.getSource().sendFeedback(Component.literal(
			"[ORQoL] 刷子大图预览缩放设为 " + value));
		return 1;
	}

	private static int setBrushPosition(CommandContext<FabricClientCommandSource> context) {
		String value = StringArgumentType.getString(context, "value").toLowerCase(java.util.Locale.ROOT);
		if (!value.equals("left") && !value.equals("crosshair") && !value.equals("right")) {
			context.getSource().sendError(Component.literal(
				"[ORQoL] 位置只能是 left / crosshair / right"));
			return 0;
		}
		OrqolConfig config = OrqolConfig.get();
		config.bigSusItemPosition = value;
		config.save();
		context.getSource().sendFeedback(Component.literal(
			"[ORQoL] 刷子大图预览位置设为 " + value));
		return 1;
	}

	private static int discordStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		String id = config.discordAppId == null ? "" : config.discordAppId.trim();
		context.getSource().sendFeedback(Component.literal(
			"[ORQoL] Discord Rich Presence: " + (config.discordRichPresence ? "开启" : "关闭")));
		context.getSource().sendFeedback(Component.literal(
			"  Application ID: " + (id.isEmpty() ? "未设置" : id)
				+ (id.isEmpty() || com.orqol.stash.DiscordRichPresence.validAppId(id) ? "" : "（格式无效）")));
		context.getSource().sendFeedback(Component.literal(
			"  连接状态: " + com.orqol.stash.DiscordRichPresence.status()));
		context.getSource().sendFeedback(Component.literal(
			"  请在 Discord Developer Portal 自建 Application，然后 /orqol discord appid <数字ID> 与 on。"));
		context.getSource().sendFeedback(Component.literal(
			"  OR+ 不使用 OR Stash 的 Application ID，也不连接 orstash.com。"));
		return 1;
	}

	private static int setDiscord(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.discordRichPresence = enabled;
		config.save();
		com.orqol.stash.DiscordRichPresence.tick();
		context.getSource().sendFeedback(Component.literal(
			"[ORQoL] Discord Rich Presence 已" + (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int setDiscordAppId(CommandContext<FabricClientCommandSource> context) {
		String id = StringArgumentType.getString(context, "id").trim();
		if (!com.orqol.stash.DiscordRichPresence.validAppId(id)) {
			context.getSource().sendError(Component.literal(
				"[ORQoL] Application ID 应为 15–22 位数字"));
			return 0;
		}
		OrqolConfig config = OrqolConfig.get();
		config.discordAppId = id;
		config.save();
		com.orqol.stash.DiscordRichPresence.tick();
		context.getSource().sendFeedback(Component.literal(
			"[ORQoL] Discord Application ID 已保存：" + id));
		return 1;
	}

	private static int protectStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 考古保护: "
			+ (config.protectSuspiciousBlocks ? "开" : "关")
			+ "（拿铲子时不能挖可疑沙砾/沙子，也不能挖它们下方的方块；按住潜行可强制挖掘）"));
		context.getSource().sendFeedback(Component.literal("  /orqol protect on|off"));
		return 1;
	}

	private static int setProtect(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.protectSuspiciousBlocks = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal(
			"[ORQoL] 考古保护已" + (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int langStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 汉化与聊天翻译"
			+ (config.langEnabled ? "已开启" : "已关闭") + "，词典 " + com.orqol.lang.Lang.dictionarySize() + " 条"
			+ "（/orqol lang on|off|toggle|reload）"));
		return 1;
	}

	private static int setLang(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		com.orqol.lang.Lang.setEnabled(enabled);
		context.getSource().sendFeedback(Component.literal("[ORQoL] 汉化已" + (enabled ? "开启" : "关闭")));
		return 1;
	}


	private static int langToggle(CommandContext<FabricClientCommandSource> context) {
		com.orqol.lang.Lang.toggle();
		langStatus(context);
		return 1;
	}

	private static int reloadLang(CommandContext<FabricClientCommandSource> context) {
		com.orqol.lang.Lang.reload();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 词典已重载: "
			+ com.orqol.lang.Lang.dictionarySize() + " 条"));
		return 1;
	}


	private static int gestureStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal(String.format(
			"[ORQoL] 动作部件偏移 (%.2f, %.2f, %.2f) 缩放 %.2f（/orqol gesture offset <x> <y> <z> | scale <v> | reset）",
			config.gestureOffsetX, config.gestureOffsetY, config.gestureOffsetZ, config.gestureScale)));
		return 1;
	}

	private static int setGestureOffset(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		config.gestureOffsetX = DoubleArgumentType.getDouble(context, "x");
		config.gestureOffsetY = DoubleArgumentType.getDouble(context, "y");
		config.gestureOffsetZ = DoubleArgumentType.getDouble(context, "z");
		config.save();
		context.getSource().sendFeedback(Component.literal(String.format(
			"[ORQoL] 动作部件偏移已设为 (%.2f, %.2f, %.2f)",
			config.gestureOffsetX, config.gestureOffsetY, config.gestureOffsetZ)));
		return 1;
	}

	private static int setGestureScale(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		config.gestureScale = DoubleArgumentType.getDouble(context, "value");
		config.save();
		context.getSource().sendFeedback(Component.literal(String.format(
			"[ORQoL] 动作部件缩放已设为 %.2f", config.gestureScale)));
		return 1;
	}

	private static int resetGesture(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		config.gestureOffsetX = 0.0;
		config.gestureOffsetY = 0.0;
		config.gestureOffsetZ = 0.0;
		config.gestureScale = 1.0;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 动作部件偏移已重置"));
		return 1;
	}

	/** 漆面兼容的状态与开关：光影下的 finish 靠自建烘焙图集实现，A/B 对照时要能一键关掉。 */
	private static int finishStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 炫彩兼容（光影下 finish）: "
			+ (config.finishCompatibility ? "开启（自建烘焙图集）" : "关闭（用服务端原生贴图）")));
		return 1;
	}

	private static int setFinish(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.finishCompatibility = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 炫彩兼容已"
			+ (enabled ? "开启" : "关闭") + "（下一帧生效；开光影时对比同一件物品即可看出差异）"));
		return 1;
	}

	private static int tintStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 家具染色(firework tint): "
			+ (config.neutralizeFireworkTint ? "全部中和（显示模型原色）" : "保持服务器颜色")
			+ "（/orqol tint on|off）"));
		return 1;
	}

	private static int setTint(CommandContext<FabricClientCommandSource> context, boolean neutralise) {
		OrqolConfig config = OrqolConfig.get();
		config.neutralizeFireworkTint = neutralise;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 家具染色已"
			+ (neutralise ? "中和（立即生效，/orqol tint off 可还原）" : "恢复为服务器颜色")));
		return 1;
	}

	private static int info(CommandContext<FabricClientCommandSource> context) {
		FabricClientCommandSource source = context.getSource();
		Minecraft minecraft = source.getClient();
		OrqolConfig config = OrqolConfig.get();
		LocalPlayer player = source.getPlayer();

		source.sendFeedback(Component.literal("[ORQoL] 状态"));
		source.sendFeedback(Component.literal("  服务器: "
			+ (minecraft.getCurrentServer() == null ? "<单人>" : minecraft.getCurrentServer().ip)
			+ (OrqolGate.isOriginRealms() ? " (OriginRealms 判定: 是)" : " (OriginRealms 判定: 否)")));
		source.sendFeedback(Component.literal("  汉化与聊天翻译 " + (config.translationEnabled() ? "开" : "关")));
		source.sendFeedback(Component.literal("  HUD: " + (config.rocketHudEnabled ? "开" : "关")
			+ ", 上移 " + config.rocketHudRowOffset + " 格, 右移 " + config.rocketHudXOffset + "px"
			+ (config.rocketHudPreview ? ", 预览开" : "")));
		if (config.backSwagPreview) {
			source.sendFeedback(Component.literal("  背饰预览: 开（自己背后挂了示例箱子）"));
		}

		if (player == null) {
			source.sendFeedback(Component.literal("  玩家: 不在世界中"));
			return 1;
		}
		ItemStack boots = player.getItemBySlot(EquipmentSlot.FEET);
		RocketBootsData.Data data = RocketBootsData.read(boots);
		if (data.isRocket()) {
			source.sendFeedback(Component.literal("  火箭靴: " + String.format("%.1f", data.fuelRemaining()) + "/"
				+ data.fuelTotal() + " (" + String.format("%.0f", 100.0 * data.fuelRemaining() / data.fuelTotal())
				+ "%)"));
		} else {
			Float model = RocketBootsData.customModelData(boots);
			String hint = model != null && model == RocketBootsData.ROCKET_BOOT_MODEL_DATA
				? (com.orqol.BuildInfo.release()
					? "（模型是火箭靴，但没有读到燃料数据，可能是耐久或服务端数据未同步）"
					: "（模型是火箭靴但没有读到燃料数据，试试 /orqol debug）")
				: "（当前脚上不是火箭靴：cmd=" + model + "，火箭靴为 5；穿上火箭靴再试）";
			source.sendFeedback(Component.literal("  火箭靴: 未识别 - " + RocketBootsData.describe(boots) + " " + hint));
		}
		return 1;
	}


	private static int hudStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal("[ORQoL] HUD "
			+ (config.rocketHudEnabled ? "开启" : "关闭")
			+ "，上移 " + config.rocketHudRowOffset + " 格，右移 " + config.rocketHudXOffset + "px"
			+ "（/orqol hud on|off|offset <格> <像素>|reset）"));
		return 1;
	}

	private static int chatAiStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 翻译接口 " + config.selectedMode()
			+ "，在线翻译" + (config.onlineTranslation() ? "已启用" : "未启用")));
		return 1;
	}

	private static int setChatAiKey(CommandContext<FabricClientCommandSource> context) {
		String value = StringArgumentType.getString(context, "value").trim();
		OrqolConfig config = OrqolConfig.get();
		synchronized (config) { config.chatAiApiKey = value; }
		config.save();
		com.orqol.lingua.LinguaPort.refreshChatAiSettings();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 已保存 API Key：" + mask(value)));
		context.getSource().sendFeedback(Component.literal("[ORQoL] 提示：命令会留在聊天记录与日志里，建议用完删掉那行历史。"));
		return 1;
	}

	private static int setChatAiEndpoint(CommandContext<FabricClientCommandSource> context) {
		String value = StringArgumentType.getString(context, "value").trim();
		OrqolConfig config = OrqolConfig.get();
		if (!com.orqol.lang.TranslationApi.validUrl(value)) {
			context.getSource().sendFeedback(Component.literal("[OR+] 请填写有效的 HTTPS 接口地址"));
			return 0;
		}
		synchronized (config) {
			if (!com.orqol.lang.TranslationApi.sameOrigin(config.chatAiEndpoint, value)) {
				config.chatAiApiKey = "";
				context.getSource().sendFeedback(Component.literal("[OR+] 地址已切换，请重新填写密钥"));
			}
			config.chatAiEndpoint = com.orqol.lang.TranslationApi.normalize(value);
		}
		config.save();
		com.orqol.lingua.LinguaPort.refreshChatAiSettings();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 聊天 AI 端点：" + value));
		return 1;
	}

	private static int setChatAiModel(CommandContext<FabricClientCommandSource> context) {
		String value = StringArgumentType.getString(context, "value").trim();
		OrqolConfig config = OrqolConfig.get();
		synchronized (config) { config.chatAiModel = value; }
		config.save();
		com.orqol.lingua.LinguaPort.refreshChatAiSettings();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 聊天 AI 模型：" + value));
		return 1;
	}

	/** 只显示前后各 4 位，避免截图/录屏泄露。 */
	private static String mask(String value) {
		if (value == null || value.length() <= 8) {
			return "****";
		}
		return value.substring(0, 4) + "…" + value.substring(value.length() - 4);
	}

	private static int setEnabled(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.rocketHudEnabled = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] HUD 已" + (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int setOffset(CommandContext<FabricClientCommandSource> context) {
		int rows = IntegerArgumentType.getInteger(context, "rows");
		int pixels = IntegerArgumentType.getInteger(context, "pixels");
		OrqolConfig config = OrqolConfig.get();
		config.rocketHudRowOffset = rows;
		config.rocketHudXOffset = pixels;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] HUD 偏移: 上移 " + rows + " 格, 右移 " + pixels + "px"));
		return 1;
	}

	private static int resetOffset(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		config.rocketHudRowOffset = 0;
		config.rocketHudXOffset = 0;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] HUD 偏移已重置"));
		return 1;
	}

	private static int streakStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		int count = com.orqol.client.StreakTasks.entries().size();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 提交清单显示"
			+ (config.streakHudEnabled ? "开启" : "关闭")
			+ "，位置 " + (config.streakHudX < 0 ? "自动右上角" : config.streakHudX + "," + config.streakHudY)
			+ "，已记录 " + count + " 项"
			+ "（/orqol streak on|off|offset <x> <y>|reset）"));
		return 1;
	}

	private static int streakAutoStatus(CommandContext<FabricClientCommandSource> context) {
		context.getSource().sendFeedback(Component.literal("[ORQoL] 进服自动请求 /streaks："
			+ (OrqolConfig.get().streakAutoRequest ? "开启" : "关闭（默认）")));
		return 1;
	}

	private static int setStreakAuto(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.streakAutoRequest = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 进服自动请求 /streaks 已"
			+ (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int setStreakHud(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.streakHudEnabled = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 提交清单显示已"
			+ (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int setStreakOffset(CommandContext<FabricClientCommandSource> context) {
		int x = IntegerArgumentType.getInteger(context, "x");
		int y = IntegerArgumentType.getInteger(context, "y");
		OrqolConfig config = OrqolConfig.get();
		config.streakHudX = x;
		config.streakHudY = y;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 提交清单位置: "
			+ (x < 0 ? "自动右上角" : x + "," + y)));
		return 1;
	}

	private static int resetStreakHud(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		config.streakHudX = -1;
		config.streakHudY = 6;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 提交清单位置已重置为右上角"));
		return 1;
	}

	private static int macroStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		FabricClientCommandSource source = context.getSource();
		source.sendFeedback(Component.literal("[ORQoL] 服务器指令快捷键: "
			+ (config.commandMacrosEnabled ? "开" : "关")));
		CommandMacros.defaults().keySet().forEach(id -> {
			var mapping = CommandMacros.mappings().get(id);
			String key = mapping == null ? "?" : mapping.getTranslatedKeyMessage().getString();
			source.sendFeedback(Component.literal("  " + id + " [" + key + "] -> /"
				+ CommandMacros.command(config, id)));
		});
		source.sendFeedback(Component.literal("  改键: 选项 > 控制 > 按键绑定 > ORQoL；改指令: /orqol macro set <名字> <指令>"));
		return 1;
	}

	private static int setMacro(CommandContext<FabricClientCommandSource> context) {
		String name = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "name");
		String command = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "command");
		if (!CommandMacros.defaults().containsKey(name)) {
			context.getSource().sendError(Component.literal("[ORQoL] 没有名为 " + name + " 的宏，可选: "
				+ String.join(", ", CommandMacros.defaults().keySet())));
			return 0;
		}
		OrqolConfig config = OrqolConfig.get();
		if (config.commandMacros == null) {
			config.commandMacros = new java.util.LinkedHashMap<>();
		}
		config.commandMacros.put(name, command.trim());
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] " + name + " 现在发送 /"
			+ command.trim().replaceAll("^/+", "")));
		return 1;
	}

	private static int setMacros(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.commandMacrosEnabled = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 服务器指令快捷键已" + (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int cullStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 模型剔除优化: "
			+ (config.cullingOptimization ? "开" : "关")
			+ "（用 /orqol cull on|off 切换；装饰物消失就关掉它）"));
		return 1;
	}

	private static int setCulling(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.cullingOptimization = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 模型剔除优化已" + (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int safeStatus(CommandContext<FabricClientCommandSource> context) {
		boolean on = OrqolConfig.get().safeMode;
		context.getSource().sendFeedback(Component.literal("[ORQoL] 安全模式: "
			+ (on ? "开（OR+ 的运行时行为全部停掉）" : "关（正常）") + "（/orqol safe on|off）"));
		return 1;
	}

	private static int setSafeMode(CommandContext<FabricClientCommandSource> context, boolean on) {
		OrqolConfig config = OrqolConfig.get();
		config.safeMode = on;
		config.save();
		com.orqol.lang.Lang.refreshTranslationState();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 安全模式已"
			+ (on ? "开启：翻译/提示扫描/方块预测/剔除/交互/头像层全部停用" : "关闭：恢复正常")
			+ "（立即生效）"));
		return 1;
	}

	private static int statueStatus(CommandContext<FabricClientCommandSource> context) {
		boolean on = OrqolConfig.get().statueShaderFix;
		context.getSource().sendFeedback(Component.literal("[ORQoL] 光影下雕像修复: "
			+ (on ? "开（默认；补回位移 + 玩家模型部件 + 服务器材质调色板）" : "关（光影下雕像消失，用于对照）")
			+ "；光影生效状态: " + (com.orqol.render.IrisProbe.shadersInUse() ? "是" : "否")));
		return 1;
	}

	private static int setStatueFix(CommandContext<FabricClientCommandSource> context, boolean on) {
		OrqolConfig config = OrqolConfig.get();
		config.statueShaderFix = on;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 光影下雕像位移补偿已"
			+ (on ? "开启" : "关闭") + "（立即生效；关掉即回到「光影下雕像消失」的原状）"));
		return 1;
	}

	private static int skinStatus(CommandContext<FabricClientCommandSource> context) {		boolean on = OrqolConfig.get().skinCacheRepair;
		context.getSource().sendFeedback(Component.literal("[ORQoL] 领域界面头像修复: "
			+ (on ? "开（默认；翻页时丢弃并重取皮肤缓存，纹理已失效的兜底默认皮肤）"
				: "关（翻页后头像变空不会自动修复）")
			+ "（用 /orqol skins on|off 切换）"));
		return 1;
	}

	private static int setSkinRepair(CommandContext<FabricClientCommandSource> context, boolean on) {
		OrqolConfig config = OrqolConfig.get();
		config.skinCacheRepair = on;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 领域界面头像修复已"
			+ (on ? "开启" : "关闭") + "（改动立即生效，可当场翻页验证）"));
		return 1;
	}

	private static int interactStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 自定义方块右键: "
			+ (config.customBlockItemPass ? "优化开启" : "优化关闭，按原版处理")
			+ "（用 /orqol interact on|off 切换）"));
		context.getSource().sendFeedback(Component.literal("  智能主副手交互: "
			+ (config.smartBlockHands ? "开" : "关") + "（/orqol interact hands on|off，主动潜行绕过）"));
		context.getSource().sendFeedback(Component.literal("  服务器判定: "
			+ (config.customBlockServerSneak ? "仅确认能贴放的建筑操作模拟潜行" : "按原样发送")
			+ "（用 /orqol interact sneak on|off 切换）"));
		context.getSource().sendFeedback(Component.literal("  建筑设置: 自定义物品预览 "
			+ (config.customBlockInstantPlace ? "开" : "关") + "，连续放置 " + (config.customBlockFastPlace ? "开" : "关")
			+ "（/orqol interact instant|fast on|off）"));
		context.getSource().sendFeedback(Component.literal("  平滑破坏（独立）: "
			+ (config.customBlockBreakSmooth ? "开" : "关") + "（/orqol interact smooth on|off）"));
		context.getSource().sendFeedback(Component.literal("  资源包自动匹配 "
			+ com.orqol.compat.jade.JadeBlockNames.placementCount() + " 种方块物品，本地备用记录 "
			+ com.orqol.client.CustomBlockItemPredictor.size() + " 条（/orqol interact learned 查看）"));
		return 1;
	}

	private static int setInstantPlace(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.customBlockInstantPlace = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 自定义方块即时预览已" + (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int setFastPlace(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.customBlockFastPlace = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 连续放置（去掉右键冷却）已"
			+ (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int setBreakSmooth(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.customBlockBreakSmooth = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 平滑破坏已"
			+ (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int blockStates(CommandContext<FabricClientCommandSource> context) {
		FabricClientCommandSource source = context.getSource();
		var learned = com.orqol.client.CustomBlockItemPredictor.list();
		source.sendFeedback(Component.literal("[ORQoL] 已自动匹配 "
			+ com.orqol.compat.jade.JadeBlockNames.placementCount() + " 种方块物品，主副手均可直接使用。"
			+ "另有 " + learned.size() + " 条备用外观记录。"));
		learned.forEach((item, state) -> source.sendFeedback(Component.literal("  " + item + " -> "
			+ state.instrument() + " note=" + state.note() + (state.powered() ? " powered" : ""))));
		return 1;
	}


	private static int setSmartHands(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.smartBlockHands = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 智能主副手交互已" + (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int setSneak(CommandContext<FabricClientCommandSource> context, boolean sneak) {
		OrqolConfig config = OrqolConfig.get();
		config.customBlockServerSneak = sneak;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 建筑放置模拟潜行已"
			+ (sneak ? "开启" : "关闭")));
		return 1;
	}

	private static int setInteract(CommandContext<FabricClientCommandSource> context, boolean passThrough) {
		OrqolConfig config = OrqolConfig.get();
		config.customBlockItemPass = passThrough;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 自定义方块右键已"
			+ (passThrough ? "开启交互优化" : "关闭交互优化，按原版处理")));
		return 1;
	}
}

