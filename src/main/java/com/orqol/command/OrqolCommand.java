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
		// The release build hands this mod to people who only play: the diagnostic commands are not
		// registered at all (not hidden, absent), so nobody can switch on the UI dump and turn the log
		// into a hundred megabytes by typing the wrong thing.
		boolean release = com.orqol.BuildInfo.release();

		root.executes(OrqolCommand::help);
		root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("help")
			.executes(OrqolCommand::help));

		root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("info")
			.executes(OrqolCommand::info));

		if (!release) {
			root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("debug")
				.executes(OrqolCommand::debug));
		}

		LiteralArgumentBuilder<FabricClientCommandSource> config = LiteralArgumentBuilder.literal("config");
		config.executes(context -> {
			Minecraft client = Minecraft.getInstance();
			if (client != null && client.gui != null) {
				client.gui.setScreen(new com.orqol.client.OrqolConfigScreen());
			}
			return 1;
		});
		root.then(config);

		LiteralArgumentBuilder<FabricClientCommandSource> chatai = LiteralArgumentBuilder.literal("chatai");
		chatai.executes(OrqolCommand::chatAiStatus);
		chatai.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setChatAi(context, true)));
		chatai.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setChatAi(context, false)));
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
		if (!release) {
			hud.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("preview")
				.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
					.executes(context -> setPreview(context, true)))
				.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
					.executes(context -> setPreview(context, false))));
			hud.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("offset")
				.then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("rows", IntegerArgumentType.integer(-10, 10))
					.then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("pixels", IntegerArgumentType.integer(-200, 200))
						.executes(OrqolCommand::setOffset))));
		}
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
		streak.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("dump")
			.executes(OrqolCommand::dumpStreak));
		streak.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("offset")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("x",
					IntegerArgumentType.integer(-1, 4000))
				.then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("y",
						IntegerArgumentType.integer(-100, 2000))
					.executes(OrqolCommand::setStreakOffset))));
		root.then(streak);

		{
			// 背饰预览是排障手段，正式版也保留（6.2.10）：数据/姿势哪一层出问题都靠它区分。
			LiteralArgumentBuilder<FabricClientCommandSource> backswag = LiteralArgumentBuilder.literal("backswag");
			backswag.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("preview")
				.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
					.executes(context -> setBackSwagPreview(context, true)))
				.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
					.executes(context -> setBackSwagPreview(context, false))));
			root.then(backswag);
		}

		{
			// 申请弹窗/提醒的本地测试入口：不用真等别人 TP 你，直接把一条「服务器原文」喂给
			// InteractionAlerts，走完整条链路（匹配 → Toast → 弹窗），正式版保留以便排障。
			LiteralArgumentBuilder<FabricClientCommandSource> alert = LiteralArgumentBuilder.literal("alert");
			LiteralArgumentBuilder<FabricClientCommandSource> test = LiteralArgumentBuilder.literal("test");
			for (String kind : new String[] {"tp", "tpahere", "trade", "friend", "mention", "msg"}) {
				test.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal(kind)
					.executes(context -> testAlert(context, kind)));
			}
			alert.then(test);
			alert.executes(context -> {
				context.getSource().sendFeedback(Component.literal(
					"/orqol alert test <tp|tpahere|trade|friend|mention|msg> — 本地模拟一条申请，用于测试提醒与确认弹窗"));
				return 1;
			});
			root.then(alert);
		}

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

		if (!release) {
			root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("look")
				.executes(OrqolCommand::look));

			root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("dig")
				.executes(OrqolCommand::dig));

			root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("watch")
				.executes(OrqolCommand::watch));

			root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("held")
				.executes(OrqolCommand::held));
			root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("tooltip")
				.executes(OrqolCommand::tooltip));

			LiteralArgumentBuilder<FabricClientCommandSource> blockstates =
				LiteralArgumentBuilder.literal("blockstates");
			blockstates.executes(OrqolCommand::blockStates);
			blockstates.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("clear")
				.executes(OrqolCommand::clearBlockStates));
			root.then(blockstates);
		}

		LiteralArgumentBuilder<FabricClientCommandSource> interact = LiteralArgumentBuilder.literal("interact");
		interact.executes(OrqolCommand::interactStatus);
		interact.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setInteract(context, true)));
		interact.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setInteract(context, false)));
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

		if (!release) {
			// tooltip 结构诊断：把每个叶子的文本/字体/颜色写进 logs/orqol-tooltip.txt
			LiteralArgumentBuilder<FabricClientCommandSource> tooltip =
				LiteralArgumentBuilder.literal("tooltip");
			tooltip.executes(context -> {
				com.orqol.lang.Lang.setTooltipDump(!com.orqol.lang.Lang.tooltipDump());
				context.getSource().sendFeedback(Component.literal(
					"[ORQoL] tooltip 结构诊断：" + (com.orqol.lang.Lang.tooltipDump() ? "开" : "关")));
				return 1;
			});
			tooltip.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
				.executes(context -> {
					com.orqol.lang.Lang.setTooltipDump(true);
					context.getSource().sendFeedback(Component.literal("[ORQoL] tooltip 结构诊断：开"));
					return 1;
				}));
			tooltip.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
				.executes(context -> {
					com.orqol.lang.Lang.setTooltipDump(false);
					context.getSource().sendFeedback(Component.literal("[ORQoL] tooltip 结构诊断：关"));
					return 1;
				}));
			root.then(tooltip);
		}

		LiteralArgumentBuilder<FabricClientCommandSource> prof = LiteralArgumentBuilder.literal("prof");
		prof.executes(context -> {
			com.orqol.Prof.toggle();
			context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal(
				"[ORQoL] 性能计数：" + (com.orqol.Prof.enabled() ? "开" : "关")));
			return 1;
		});
		root.then(prof);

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
		if (!release) {
			lang.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("dump")
				.executes(OrqolCommand::dumpLang));
			lang.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("harvest")
				.executes(OrqolCommand::langStatus)
				.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
					.executes(context -> setHarvest(context, true)))
				.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
					.executes(context -> setHarvest(context, false))));
		}
		root.then(lang);

		// 考古保护：拿铲子时禁止挖可疑沙砾/沙子及其下方方块。
		LiteralArgumentBuilder<FabricClientCommandSource> protect = LiteralArgumentBuilder.literal("protect");
		protect.executes(OrqolCommand::protectStatus);
		protect.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on")
			.executes(context -> setProtect(context, true)));
		protect.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off")
			.executes(context -> setProtect(context, false)));
		root.then(protect);

		// 扫描背包与当前打开的容器，把物品文本一次性收进词表（无需鼠标悬停）。
		if (!release) {
			LiteralArgumentBuilder<FabricClientCommandSource> scan = LiteralArgumentBuilder.literal("scan");
			scan.executes(OrqolCommand::scanTexts);
			root.then(scan);
		}

		// 乐谱导入：解析 MIDI，打开乐谱后自动把音符写进编辑器。
		LiteralArgumentBuilder<FabricClientCommandSource> music = LiteralArgumentBuilder.literal("music");
		music.executes(OrqolCommand::musicStatus);
		music.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("status")
			.executes(OrqolCommand::musicStatus));
		music.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("list")
			.executes(OrqolCommand::musicList));
		music.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("tracks")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("file",
					StringArgumentType.string())
				.executes(OrqolCommand::musicTracks)));
		music.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("menu")
			.executes(context -> {
				Minecraft.getInstance().gui.setScreen(new com.orqol.music.MusicMenuScreen());
				return 1;
			}));
		music.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("stop")
			.executes(context -> {
				com.orqol.music.MusicImport.stop();
				return 1;
			}));
		music.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("verify")
			.executes(context -> com.orqol.music.MusicImport.verifyNow()));
		music.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("resume")
			.executes(context -> {
				com.orqol.music.MusicImport.armRepair();
				return 1;
			}));
		music.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("import")
			.then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("file",
					StringArgumentType.string())
				.executes(context -> musicImport(context, 0))
				.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("auto")
					.executes(OrqolCommand::musicImportAuto))
				.then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("instrument",
						IntegerArgumentType.integer(0, 14))
					.executes(context -> musicImport(context,
						IntegerArgumentType.getInteger(context, "instrument"))))));
		root.then(music);

		return root;
	}

	private static java.nio.file.Path musicDirectory() {
		return Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("orqol-music");
	}

	private static int musicStatus(CommandContext<FabricClientCommandSource> context) {
		context.getSource().sendFeedback(Component.literal("[OR+] 乐谱导入：" + com.orqol.music.MusicImport.status()));
		context.getSource().sendFeedback(Component.literal(
			"  import <文件.mid> [乐器0-14] — 单轨，全部塞进一个页签"));
		context.getSource().sendFeedback(Component.literal(
			"  import <文件.mid> auto — 按轨道名/GM 音色自动分到多个页签"));
		context.getSource().sendFeedback(Component.literal(
			"  tracks <文件.mid> — 预览每轨会落到哪个乐器，再决定要不要 auto"));
		context.getSource().sendFeedback(Component.literal(
			"  verify — 重新读取手里的乐谱，和上次导入的 MIDI 计划核对"));
		context.getSource().sendFeedback(Component.literal(
			"  resume — 续传：只补上次计划里当前空格的缺失音，不重复已有音"));
		return 1;
	}

	private static int musicList(CommandContext<FabricClientCommandSource> context) {
		try {
			java.nio.file.Path dir = musicDirectory();
			java.nio.file.Files.createDirectories(dir);
			java.util.List<String> names = new java.util.ArrayList<>();
			try (var stream = java.nio.file.Files.list(dir)) {
				stream.filter(path -> {
					String name = path.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
					return name.endsWith(".mid") || name.endsWith(".midi");
				}).sorted().forEach(path -> names.add(path.getFileName().toString()));
			}
			if (names.isEmpty()) {
				context.getSource().sendFeedback(Component.literal(
					"[OR+] 还没有 MIDI。把文件放进 " + dir + " 后再执行 /orqol music list"));
			} else {
				context.getSource().sendFeedback(Component.literal("[OR+] 可用 MIDI（" + names.size() + "）："));
				for (String name : names) {
					context.getSource().sendFeedback(Component.literal("  " + name));
				}
			}
		} catch (Exception e) {
			context.getSource().sendError(Component.literal("[OR+] 读取目录失败: " + e.getMessage()));
		}
		return 1;
	}

	private static java.nio.file.Path resolveMusicFile(CommandContext<FabricClientCommandSource> context)
			throws Exception {
		java.nio.file.Path dir = musicDirectory();
		java.nio.file.Files.createDirectories(dir);
		String raw = StringArgumentType.getString(context, "file");
		java.nio.file.Path file = dir.resolve(raw).normalize();
		if (!file.startsWith(dir)) {
			context.getSource().sendError(Component.literal("[OR+] 文件名不合法"));
			return null;
		}
		if (!java.nio.file.Files.isRegularFile(file)) {
			java.nio.file.Path mid = java.nio.file.Path.of(file + ".mid");
			java.nio.file.Path midi = java.nio.file.Path.of(file + ".midi");
			if (java.nio.file.Files.isRegularFile(mid)) {
				file = mid;
			} else if (java.nio.file.Files.isRegularFile(midi)) {
				file = midi;
			} else {
				context.getSource().sendError(Component.literal("[OR+] 找不到文件: " + file));
				return null;
			}
		}
		return file;
	}

	private static int musicImport(CommandContext<FabricClientCommandSource> context, int instrument) {
		try {
			java.nio.file.Path file = resolveMusicFile(context);
			if (file == null) {
				return 0;
			}
			com.orqol.music.MidiImporter.Song song = com.orqol.music.MidiImporter.load(file, -1);
			com.orqol.music.MusicImport.arm(song, instrument);
			context.getSource().sendFeedback(Component.literal(
				"[OR+] " + song.notes().size() + " 个音符，约 " + (song.endSlot() / 2) + " 拍，"
					+ "乐器页签 " + instrument + "。现在右键打开空白乐谱。"));
		} catch (Exception e) {
			context.getSource().sendError(Component.literal("[OR+] 读取 MIDI 失败: " + e));
		}
		return 1;
	}

	/** /orqol music import <file> auto：按轨道名/GM 音色自动分到 15 个乐器页签。 */
	private static int musicImportAuto(CommandContext<FabricClientCommandSource> context) {
		try {
			java.nio.file.Path file = resolveMusicFile(context);
			if (file == null) {
				return 0;
			}
			com.orqol.music.MidiImporter.MultiSong song = com.orqol.music.MidiImporter.loadMulti(file);
			com.orqol.music.MusicImport.armMulti(song);
			context.getSource().sendFeedback(Component.literal(
				"[OR+] 共 " + song.parts().size() + " 条音轨，约 " + (song.endSlot() / 2)
					+ " 拍。现在右键打开空白乐谱。"));
		} catch (Exception e) {
			context.getSource().sendError(Component.literal("[OR+] 读取 MIDI 失败: " + e));
		}
		return 1;
	}

	/** /orqol music tracks <file>：预览每轨会落到哪个乐器页签。 */
	private static int musicTracks(CommandContext<FabricClientCommandSource> context) {
		try {
			java.nio.file.Path file = resolveMusicFile(context);
			if (file == null) {
				return 0;
			}
			java.util.List<com.orqol.music.MidiImporter.TrackInfo> tracks =
				com.orqol.music.MidiImporter.inspect(file);
			context.getSource().sendFeedback(Component.literal(
				"[OR+] " + file.getFileName() + " 共 " + tracks.size() + " 条有音符的轨："));
			for (com.orqol.music.MidiImporter.TrackInfo track : tracks) {
				String name = track.name().isEmpty() ? "(未命名)" : track.name();
				context.getSource().sendFeedback(Component.literal(
					"  轨 " + track.track() + " [" + name + "] GM " + track.program()
						+ " → " + com.orqol.music.MidiImporter.instrumentName(track.instrument())
						+ "（" + track.notes() + " 音）"));
			}
			context.getSource().sendFeedback(Component.literal(
				"  用 /orqol music import " + file.getFileName() + " auto 按此映射导入"));
		} catch (Exception e) {
			context.getSource().sendError(Component.literal("[OR+] 读取 MIDI 失败: " + e));
		}
		return 1;
	}

	private static int scanTexts(CommandContext<FabricClientCommandSource> context) {
		com.orqol.client.TooltipScanner.scan(net.minecraft.client.Minecraft.getInstance());
		context.getSource().sendFeedback(Component.literal("[ORQoL] 已扫描 "
			+ com.orqol.client.TooltipScanner.lastStacks() + " 个物品，新记录 "
			+ com.orqol.client.TooltipScanner.lastHarvested() + " 条文本"
			+ "（累计 " + com.orqol.lang.Lang.harvestedCount() + " 条，用 /orqol lang dump 导出）"));
		return 1;
	}

	/** /orqol help：列出全部子命令与作用。 */
	/** 模拟一条真实的申请原文，走 InteractionAlerts 的完整链路。 */
	private static int testAlert(CommandContext<FabricClientCommandSource> context, String kind) {
		String self = context.getSource().getPlayer() == null ? "You"
			: context.getSource().getPlayer().getGameProfile().name();
		String who = self;
		String text = switch (kind) {
			case "tp" -> "[!] " + who + " is requesting to teleport to you! [ACCEPT]";
			case "tpahere" -> "[!] " + who + " is requesting you teleport to them! [ACCEPT]";
			case "trade" -> "[!] " + who + " wants to trade with you! [ACCEPT]";
			case "friend" -> "[!] " + who + " sent you a friend request! [ACCEPT]";
			case "mention" -> "" + who + ": @" + self + " come here a sec";
			default -> "" + who + " whispers to you: hello there";
		};
		com.orqol.client.InteractionAlerts.resetThrottle();
		com.orqol.client.InteractionAlerts.inspect(Component.literal(text));
		context.getSource().sendFeedback(Component.literal("[ORQoL] 已模拟 " + kind + "：" + text));
		return 1;
	}

	private static int help(CommandContext<FabricClientCommandSource> context) {
		String[] lines = {
			"[ORQoL] 可用命令（/orqol <子命令>）：",
			"help — 显示这份帮助",
			"info — 显示版本、配置路径等基本信息",
			"debug — 输出调试信息（排查问题用）",
			"lang on|off|toggle|reload — 汉化开关 / 重载词典（热键 P）",
			"protect on|off — 可疑方块（考古）防护开关（热键默认未绑定）",
			"hud on|off|reset|preview|offset — 服务器 HUD 相关显示、位置与预览",
			"streak on|off|reset|dump|offset — 每日獾提交材料清单 HUD（热键 Z）",
			"backswag preview on|off — 背饰预览（背后挂示例箱子，用于核对贴背位置与穿模）",
			"macro list|on|off|set — 快捷命令宏（默认 N 导航 / G 动作菜单）",
			"interact on|off|instant|fast|smooth|sneak|learned — 音符盒方块右键交互的兼容处理",
			"cull on|off — 隐藏被遮挡方块面的剔除优化",
			"safe on|off — 安全模式（出问题时关掉实验性注入）",
			"skins on|off — 玩家头像皮肤缓存修复",
			"statue on|off — 光影下命名雕像修复（位置 + 石灰材质）",
			"music import|tracks|list|stop|status|verify|resume — MIDI 自动写乐谱（单轨/自动多音色）",
			"tint on|off — 主城展示方块免染色",
			"finish on|off — 漆面（炫彩）相关显示兼容",
			"gesture offset|scale|reset — 手势渲染的位置与缩放微调",
			"look / watch / held / dig — 开发版诊断：观察方块/手持物/挖掘情况",
			"tooltip on|off — 开发版：导出 tooltip 结构日志",
			"prof — 开发版：输出渲染耗时分析",
			"scan — 开发版：扫描背包与容器文本并入词表",
			"blockstates clear — 开发版：清空已学习的方块外观",
		};
		for (String line : lines) {
			context.getSource().sendFeedback(Component.literal(line));
		}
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
		context.getSource().sendFeedback(Component.literal("[ORQoL] 汉化: "
			+ (config.langEnabled ? "开" : "关") + "，词典 " + com.orqol.lang.Lang.dictionarySize() + " 条"
			+ "，记录: " + (config.langHarvest ? "开" : "关")
			+ "（已记录 " + com.orqol.lang.Lang.harvestedCount() + " 条）"));
		// Only advertise what this build actually registers: the release build has no dump/harvest.
		context.getSource().sendFeedback(Component.literal(com.orqol.BuildInfo.release()
			? "  /orqol lang on|off|reload"
			: "  /orqol lang on|off|reload|dump|harvest on|off"));
		return 1;
	}

	private static int setLang(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.langEnabled = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 汉化已" + (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int setHarvest(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.langHarvest = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 文本记录已" + (enabled ? "开启" : "关闭")));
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

	private static int dumpLang(CommandContext<FabricClientCommandSource> context) {
		boolean ok = com.orqol.lang.Lang.dumpHarvest();
		context.getSource().sendFeedback(Component.literal(ok
			? "[ORQoL] 已导出 config/orqol-harvest.json（" + com.orqol.lang.Lang.harvestedCount()
				+ " 条），把这个文件发我即可补译"
			: "[ORQoL] 导出失败，看日志"));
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
		context.getSource().sendFeedback(Component.literal("[ORQoL] 漆面兼容（光影下 finish）: "
			+ (config.finishCompatibility ? "开启（自建烘焙图集）" : "关闭（用服务端原生贴图）")));
		return 1;
	}

	private static int setFinish(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.finishCompatibility = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 漆面兼容已"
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

	private static int look(CommandContext<FabricClientCommandSource> context) {
		for (String line : com.orqol.debug.LookDebug.describe(context.getSource().getClient())) {
			context.getSource().sendFeedback(Component.literal("[ORQoL] " + line));
			// 聊天栏有行数上限，同时写日志，方便一次性把整份结果发回来。
			com.orqol.OrQol.LOGGER.info("[ORQoL] look {}", line);
		}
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
		source.sendFeedback(Component.literal("  enhanced 握手: "
			+ (OrqolNetworking.isHandshakeComplete() ? "成功" : "未完成")
			+ ", 待补发背饰: " + OrqolNetworking.pendingCount()));
		String unknownIds = OrqolNetworking.unknownIdSummary();
		source.sendFeedback(Component.literal("  背饰包: 收到 " + OrqolNetworking.backItemCount() + " 个"
			+ (unknownIds.isEmpty() ? "" : "，未识别包 id: " + unknownIds)));
		source.sendFeedback(Component.literal("  自定义方块清单: " + OrqolBlockRegistry.count() + " 项"
			+ "，右键" + (config.customBlockItemPass ? "交给物品" : "吞掉")));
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

	private static int debug(CommandContext<FabricClientCommandSource> context) {
		FabricClientCommandSource source = context.getSource();
		LocalPlayer player = source.getPlayer();
		if (player == null) {
			source.sendError(Component.literal("[ORQoL] 不在世界中"));
			return 0;
		}
		ItemStack boots = player.getItemBySlot(EquipmentSlot.FEET);
		source.sendFeedback(Component.literal("[ORQoL] 脚部物品组件: " + RocketBootsData.dump(boots)));
		RocketBootsData.Data data = RocketBootsData.read(boots);
		source.sendFeedback(Component.literal("[ORQoL] 解析结果: fuelTotal=" + data.fuelTotal()
			+ " fuelRemaining=" + data.fuelRemaining()));
		return 1;
	}

	private static int hudStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		context.getSource().sendFeedback(Component.literal("[ORQoL] HUD "
			+ (config.rocketHudEnabled ? "开启" : "关闭")
			+ "，上移 " + config.rocketHudRowOffset + " 格，右移 " + config.rocketHudXOffset + "px"
			+ (com.orqol.BuildInfo.release()
				? "（/orqol hud on|off|reset）"
				: "（/orqol hud on|off|offset <格> <像素>|reset）")));
		return 1;
	}

	private static int chatAiStatus(CommandContext<FabricClientCommandSource> context) {
		OrqolConfig config = OrqolConfig.get();
		boolean hasKey = config.chatAiApiKey != null && !config.chatAiApiKey.isBlank();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 聊天 AI 翻译：" +
			(config.chatAiEnabled ? "开启" : "关闭") +
			"（Key " + (hasKey ? "已配置" : "未配置") + "，模型 " + config.chatAiModel + "）"));
		return 1;
	}

	private static int setChatAi(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		// 聊天翻译是独立开关：只影响聊天，其它文本翻译不受影响。
		OrqolConfig shared = OrqolConfig.get();
		shared.chatAiEnabled = enabled;
		shared.save();
		OrqolConfig config = OrqolConfig.get();
		config.chatAiEnabled = enabled;
		config.save();
		com.orqol.lingua.LinguaPort.applyEnabled(enabled);
		com.orqol.lang.Lang.invalidateTranslationCaches();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 聊天 AI 翻译已" + (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int setChatAiKey(CommandContext<FabricClientCommandSource> context) {
		String value = StringArgumentType.getString(context, "value").trim();
		OrqolConfig config = OrqolConfig.get();
		config.chatAiApiKey = value;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 已保存 API Key：" + mask(value)));
		context.getSource().sendFeedback(Component.literal("[ORQoL] 提示：命令会留在聊天记录与日志里，建议用完删掉那行历史。"));
		return 1;
	}

	private static int setChatAiEndpoint(CommandContext<FabricClientCommandSource> context) {
		String value = StringArgumentType.getString(context, "value").trim();
		OrqolConfig config = OrqolConfig.get();
		config.chatAiEndpoint = value;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 聊天 AI 端点：" + value));
		return 1;
	}

	private static int setChatAiModel(CommandContext<FabricClientCommandSource> context) {
		String value = StringArgumentType.getString(context, "value").trim();
		OrqolConfig config = OrqolConfig.get();
		config.chatAiModel = value;
		config.save();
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
			+ "（/orqol streak on|off|offset <x> <y>|reset|dump）"));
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

	private static int dumpStreak(CommandContext<FabricClientCommandSource> context) {
		com.orqol.client.StreakTasks.dump(Minecraft.getInstance());
		context.getSource().sendFeedback(Component.literal("[ORQoL] 已把提交界面内容写入日志"));
		return 1;
	}

	private static int setPreview(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.rocketHudPreview = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal(enabled
			? "[ORQoL] 预览已开启：即使没穿火箭靴也会画一行示例格子（40/60 = 7 满 1 半 2 空）"
			: "[ORQoL] 预览已关闭"));
		return 1;
	}

	private static int setBackSwagPreview(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.backSwagPreview = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal(enabled
			? "[ORQoL] 背饰预览已开启：会往自己背后挂一个箱子，按 F5 看第三人称是否贴合（/orqol backswag preview off 关闭）"
			: "[ORQoL] 背饰预览已关闭"));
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
			+ (config.customBlockItemPass ? "交给手上的物品（可以贴上去放方块/用物品）" : "被方块吃掉（不播放音符，也不放置）")
			+ "（用 /orqol interact on|off 切换）"));
		context.getSource().sendFeedback(Component.literal("  服务器判定: "
			+ (config.customBlockServerSneak ? "本次点击按潜行处理，服务端才会真正放置" : "按原样发送")
			+ "（用 /orqol interact sneak on|off 切换）"));
		context.getSource().sendFeedback(Component.literal("  延迟补偿: 立刻本地放置 "
			+ (config.customBlockInstantPlace ? "开" : "关") + "，连续放置 " + (config.customBlockFastPlace ? "开" : "关")
			+ "（/orqol interact instant|fast on|off）"));
		context.getSource().sendFeedback(Component.literal("  已学习方块外观: "
			+ com.orqol.client.CustomBlockItemPredictor.size()
			+ " 种（放下一个就会自动记住，/orqol interact learned 查看）"));
		return 1;
	}

	private static int setInstantPlace(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		config.customBlockInstantPlace = enabled;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 本地立即放置已" + (enabled ? "开启" : "关闭")));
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
		context.getSource().sendFeedback(Component.literal("[ORQoL] 破坏防闪烁已"
			+ (enabled ? "开启" : "关闭")));
		return 1;
	}

	private static int blockStates(CommandContext<FabricClientCommandSource> context) {
		FabricClientCommandSource source = context.getSource();
		var learned = com.orqol.client.CustomBlockItemPredictor.list();
		if (learned.isEmpty()) {
			source.sendFeedback(Component.literal(
				"[ORQoL] 还没有学到自定义方块外观。拿着方块类物品放下一个，服务端回包后就会记住。"));
			return 1;
		}
		source.sendFeedback(Component.literal("[ORQoL] 已学习 " + learned.size() + " 个自定义方块外观:"));
		learned.forEach((item, state) -> source.sendFeedback(Component.literal("  " + item + " -> "
			+ state.instrument() + " note=" + state.note() + (state.powered() ? " powered" : ""))));
		return 1;
	}

	private static int clearBlockStates(CommandContext<FabricClientCommandSource> context) {
		int before = com.orqol.client.CustomBlockItemPredictor.size();
		com.orqol.client.CustomBlockItemPredictor.clear();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 已清空 " + before + " 条已学习的方块外观"));
		return 1;
	}

	private static int held(CommandContext<FabricClientCommandSource> context) {
		FabricClientCommandSource source = context.getSource();
		LocalPlayer player = source.getPlayer();
		if (player == null) {
			source.sendError(Component.literal("[ORQoL] 不在世界中"));
			return 0;
		}
		ItemStack main = player.getMainHandItem();
		ItemStack off = player.getOffhandItem();
		source.sendFeedback(Component.literal("[ORQoL] 主手: " + RocketBootsData.describe(main)));
		source.sendFeedback(Component.literal("  组件: " + RocketBootsData.dump(main)));
		if (!off.isEmpty()) {
			source.sendFeedback(Component.literal("[ORQoL] 副手: " + RocketBootsData.describe(off)));
			source.sendFeedback(Component.literal("  组件: " + RocketBootsData.dump(off)));
		}
		return 1;
	}

	/**
	 * Explains why the block under the crosshair refuses to break.
	 *
	 * <p>Prints the block state, the Origin Realms block it maps to, and every client side gate that
	 * can stop a dig: the archaeology guard, the custom block break deferral, and the destroy progress
	 * cap. A block that "cannot be broken" is one of those, or a server side tool requirement - this
	 * command tells which.
	 */
	private static int dig(CommandContext<FabricClientCommandSource> context) {
		FabricClientCommandSource source = context.getSource();
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.level == null || minecraft.player == null) {
			source.sendFeedback(Component.literal("[ORQoL] 不在世界中"));
			return 0;
		}
		if (!(minecraft.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit)) {
			source.sendFeedback(Component.literal("[ORQoL] 准星没对着方块"));
			return 0;
		}
		net.minecraft.core.BlockPos pos = hit.getBlockPos();
		net.minecraft.world.level.block.state.BlockState state = minecraft.level.getBlockState(pos);
		source.sendFeedback(Component.literal("[ORQoL] 目标 " + pos.toShortString() + "  " + state));
		source.sendFeedback(Component.literal("  方块: "
			+ net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock())));
		java.util.Optional<OrqolBlockRegistry.CustomBlock> custom = OrqolBlockRegistry.find(state);
		custom.ifPresent(block -> source.sendFeedback(Component.literal(
			"  起源领域方块: " + block.name() + (block.intractable() ? " (可交互)" : ""))));
		if (state.getBlock() instanceof net.minecraft.world.level.block.NoteBlock) {
			source.sendFeedback(Component.literal("  音符盒: instrument="
				+ state.getValue(net.minecraft.world.level.block.NoteBlock.INSTRUMENT)
				+ " note=" + state.getValue(net.minecraft.world.level.block.NoteBlock.NOTE)
				+ " powered=" + state.getValue(net.minecraft.world.level.block.NoteBlock.POWERED)));
		}
		float progress = state.getDestroyProgress(minecraft.player, minecraft.level, pos);
		source.sendFeedback(Component.literal("  破坏进度/刻: " + progress
			+ "  (自定义方块会被限到 0.04)"));
		source.sendFeedback(Component.literal("  考古保护会拦截="
			+ com.orqol.client.SuspiciousBlockGuard.shouldBlock(minecraft, pos)
			+ "   潜行可强制，/orqol protect off 可关闭"));
		source.sendFeedback(Component.literal("  自定义方块延迟破坏="
			+ com.orqol.client.BreakFlickerFilter.deferBreak(minecraft, pos)));
		source.sendFeedback(Component.literal("  手持: "
			+ RocketBootsData.describe(minecraft.player.getMainHandItem())));
		return 1;
	}

	private static int watch(CommandContext<FabricClientCommandSource> context) {
		com.orqol.client.BreakFlickerFilter.startWatch();
		context.getSource().sendFeedback(Component.literal(
			"[ORQoL] 开始记录身边 8 格的方块变化 20 秒（写到 logs/latest.log）"));
		context.getSource().sendFeedback(Component.literal(
			"  现在去破坏那个会闪的自定义方块，然后把 latest.log 里带 [ORQoL] block update 的行发我"));
		return 1;
	}

	/** Dumps how each tooltip line of the held item is built (plain text, translation key, siblings). */
	private static int tooltip(CommandContext<FabricClientCommandSource> context) {
		FabricClientCommandSource source = context.getSource();
		LocalPlayer player = source.getPlayer();
		net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
		if (player == null || minecraft.level == null) {
			source.sendError(Component.literal("[ORQoL] 不在世界中"));
			return 0;
		}
		ItemStack held = player.getMainHandItem();
		source.sendFeedback(Component.literal("[ORQoL] 主手 " + RocketBootsData.describe(held) + " 的 tooltip:"));
		java.util.List<net.minecraft.network.chat.Component> lines = held.getTooltipLines(
			net.minecraft.world.item.Item.TooltipContext.of(minecraft.level), player,
			net.minecraft.world.item.TooltipFlag.NORMAL);
		int index = 0;
		for (net.minecraft.network.chat.Component line : lines) {
			source.sendFeedback(Component.literal("  [" + index++ + "] " + describeLine(line, 0)));
		}
		// Same tooltip again with translation switched off: the raw server lines plus the verdict for
		// every adjacent pair. Both go to the log, so a stuck sentence can be diagnosed from the file.
		java.util.List<net.minecraft.network.chat.Component> raw;
		com.orqol.lang.Lang.setRawMode(true);
		try {
			raw = held.getTooltipLines(net.minecraft.world.item.Item.TooltipContext.of(minecraft.level),
				player, net.minecraft.world.item.TooltipFlag.NORMAL);
		} finally {
			com.orqol.lang.Lang.setRawMode(false);
		}
		source.sendFeedback(Component.literal("[ORQoL] 原文 " + raw.size() + " 行，译文 " + lines.size() + " 行："));
		index = 0;
		for (net.minecraft.network.chat.Component line : raw) {
			source.sendFeedback(Component.literal("  raw[" + index++ + "] " + describeLine(line, 0)));
		}
		for (int i = 0; i + 1 < raw.size(); i++) {
			source.sendFeedback(Component.literal("  合并判断 [" + i + "]+[" + (i + 1) + "] "
				+ com.orqol.lang.Lang.pairDecision(raw, i)));
		}
		return 1;
	}

	private static String describeLine(net.minecraft.network.chat.Component line, int depth) {
		StringBuilder builder = new StringBuilder();
		String kind = line.getContents().getClass().getSimpleName();
		if (kind.isEmpty()) {
			kind = "Text";
		}
		builder.append(kind).append(" \"")
			.append(line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents key
				? key.getKey()
				: line.getString())
			.append("\"");
		if (!line.getSiblings().isEmpty()) {
			for (net.minecraft.network.chat.Component child : line.getSiblings()) {
				builder.append(" + ");
				if (depth < 3) {
					builder.append(describeLine(child, depth + 1));
				} else {
					builder.append('"').append(child.getString()).append('"');
				}
			}
		}
		return builder.toString();
	}

	private static int setUiDebug(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		com.orqol.lang.Lang.setScreenProbe(enabled);
		context.getSource().sendFeedback(Component.literal("[ORQoL] 界面文本诊断已"
			+ (enabled ? "开启（每一行绘制都会写入日志，看完记得关闭）" : "关闭")));
		return 1;
	}

	private static int setSneak(CommandContext<FabricClientCommandSource> context, boolean sneak) {
		OrqolConfig config = OrqolConfig.get();
		config.customBlockServerSneak = sneak;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 自定义方块右键的服务器潜行判定已"
			+ (sneak ? "开启" : "关闭")));
		return 1;
	}

	private static int setInteract(CommandContext<FabricClientCommandSource> context, boolean passThrough) {
		OrqolConfig config = OrqolConfig.get();
		config.customBlockItemPass = passThrough;
		config.save();
		context.getSource().sendFeedback(Component.literal("[ORQoL] 自定义方块右键已"
			+ (passThrough ? "改为执行手上物品" : "改回吞掉交互（不播放音符）")));
		return 1;
	}
}

