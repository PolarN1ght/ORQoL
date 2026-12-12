package com.orqol.music;

import com.orqol.OrQol;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Drives the Origin Realms music sheet composer from a parsed MIDI song.
 *
 * <p>Every composer button is a {@code ClickEvent.Custom} on a text run; clicking one sends a
 * {@code ServerboundCustomClickActionPacket}. The editor state lives on the server. Sending actions
 * as fast as possible made the server drop clicks (only 6 of 14 test notes survived), so the driver
 * now sends one action, waits for the redrawn dialog (or a short timeout for no-op clicks such as a
 * clamped page reset), then sends the next one.
 */
public final class MusicImport {
	/** Minimum ticks between two actions; 3 ticks ≈ 6.7 actions/s, which the server accepts. */
	private static final int MIN_INTERVAL_TICKS = 3;
	/** If a no-op click (tab/page/pitch/length) does not redraw the dialog, continue after this many ticks. */
	private static final int STALL_LIMIT = 4;
	/**
	 * A real cell click must redraw the dialog. If it does not, never send the next note blindly:
	 * keep waiting up to 30 s, then stop the import instead of risking a lost note. The player can
	 * always close the composer (ESC) or /orqol music stop earlier.
	 */
	private static final int CELL_STALL_LIMIT = 600;
	private static final int MAX_PAGE_START = 480;
	/** Lowest / highest playable pitch index (0 = C2) for each composer tab. */
	private static final int[] MIN_PITCH = {
		0, 13, 0, 4, 4, 7, 12, 8, 0, 12, 0, 19, 24, 16, 12
	};
	private static final int[] MAX_PITCH = {
		59, 46, 59, 47, 52, 43, 48, 40, 24, 57, 0, 59, 59, 48, 47
	};

	private static List<Job> pending;
	private static boolean pendingRepair;
	private static boolean repairMode;
	private static String lastImportName = "";
	private static boolean planLoaded;

	private static boolean running;
	private static List<Action> actions = new ArrayList<>();
	private static int cursor;
	private static int totalActions;
	private static int totalCells;
	private static int sentCells;
	private static int offComposerTicks;
	private static int progressTicks;
	private static int cooldown;
	private static int stall;
	/** True when the last action was a cell click, so the redraw wait must not fall through early. */
	private static boolean waitingForCell;
	private static boolean stoppedEarly;
	private static int completionTicks;
	private static String completionMessage = "";

	/** The notes the importer actually clicked, per instrument tab; compared with the sheet item. */
	private static Map<Integer, List<SheetLines.Note>> plan = Map.of();
	/** Sheet content before the import, so pre-existing notes are not reported as extras. */
	private static Map<Integer, List<SheetLines.Note>> baseline = Map.of();
	private static boolean baselineRead;
	private static int planTotal;
	private static int sheetTempo = -1;
	private static int rangeFolds;
	private static List<MidiImporter.Alteration> writeFolds = new ArrayList<>();
	private static int chordSkipCount;
	private static MidiImporter.Stats lastStats;

	private static boolean checkPending;
	private static int checkDelay;
	private static int checkAttempts;
	private static int compareAttempts;
	private static SheetLines.Comparison lastComparison;
	private static boolean lastCheckReadable;
	private static final FontDescription OVERLAY_FONT = new FontDescription.Resource(
		Identifier.fromNamespaceAndPath("orqol", "cjk"));

	private record Job(int instrument, List<MidiImporter.Note> notes) {
	}

	/** Incremented by {@code GuiSetScreenMixin} every time the client opens a screen. */
	private static long screenEpoch;
	private static long lastEpoch;

	private static Screen cachedScreen;
	private static boolean cachedComposer;

	private MusicImport() {
	}

	/** Called from the screen hook; a new dialog means the previous action has been processed. */
	public static void bumpScreenEpoch() {
		screenEpoch++;
	}

	/** True while packets are being sent; the input-block mixin uses this to swallow clicks. */
	public static boolean isRunning() {
		return running;
	}

	/** A full import plan from this session is still in memory, so a repair pass is possible. */
	public static boolean hasResumePlan() {
		if (running || pending != null) {
			return false;
		}
		ensurePlanLoaded();
		return planTotal > 0 && !plan.isEmpty();
	}

	public static int planNotes() {
		ensurePlanLoaded();
		return planTotal;
	}

	public static String resumeLabel() {
		return lastImportName.isEmpty() ? "上次导入" : lastImportName;
	}

	/**
	 * Repair-style resume: open the same sheet, then only fill plan notes whose slot is still
	 * empty. Never touches existing notes, so it cannot duplicate/toggle what was already written.
	 */
	public static void armRepair() {
		Minecraft minecraft = Minecraft.getInstance();
		if (running || pending != null) {
			send(minecraft, "[OR+] 先停止当前导入，再续传。", ChatFormatting.RED);
			return;
		}
		if (!hasResumePlan()) {
			send(minecraft, "[OR+] 没有可续传的导入记录：先完整导入一次。", ChatFormatting.YELLOW);
			return;
		}
		pendingRepair = true;
		completionTicks = 0;
		actions.clear();
		cursor = 0;
		lastComparison = null;
		checkPending = false;
		stoppedEarly = false;
		send(minecraft, "[OR+] 已准备续传「" + resumeLabel()
			+ "」：请右键打开刚才那张乐谱；只补空格缺失音，不会重复点已有音。", ChatFormatting.AQUA);
	}

	/** Drawn after the current screen by {@code MusicOverlayMixin}; also covers the composer dialog. */
	public static void renderOverlay(GuiGraphicsExtractor graphics) {
		String text;
		int color;
		if (running) {
			if (waitingForCell && stall >= STALL_LIMIT) {
				text = "服务端响应慢，等待中 " + Math.min(CELL_STALL_LIMIT / 20, (stall + 19) / 20)
					+ " 秒，请不要操作";
			} else {
				text = sentCells == 0
					? "乐谱导入准备中，请不要操作"
					: "乐谱导入中 " + sentCells + "/" + totalCells + "，请不要操作";
			}
			color = 0xFFFFD54F;
		} else if (completionTicks != 0) {
			text = completionMessage;
			if (checkPending) {
				color = 0xFFFFD54F;
			} else if (lastComparison != null && !lastComparison.passed()) {
				color = 0xFFFF5555;
			} else if (!lastCheckReadable || hasSourceChange()) {
				color = 0xFFFFD54F;
			} else {
				color = 0xFF55FF55;
			}
		} else {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.font == null) {
			return;
		}
		Font font = minecraft.font;
		Component component = Component.literal(text).withStyle(style -> style.withFont(OVERLAY_FONT));
		int width = font.width(component) + 24;
		int height = 22;
		int x = (graphics.guiWidth() - width) / 2;
		int y = graphics.guiHeight() / 2 - 100;
		graphics.fill(x, y, x + width, y + height, 0xD0000000);
		graphics.fill(x, y, x + width, y + 1, color);
		graphics.fill(x, y + height - 1, x + width, y + height, color);
		graphics.text(font, component, x + 12, y + 7, color, true);
	}

	/** Arms an import; it starts when the music sheet composer next opens. */
	public static void arm(MidiImporter.Song song, int instrument) {
		pending = List.of(new Job(Math.max(0, Math.min(14, instrument)), song.notes()));
		running = false;
		completionTicks = 0;
		actions.clear();
		cursor = 0;
		resetCheckState();
		lastStats = song.stats();
		lastImportName = song.name();
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player != null) {
			minecraft.player.sendSystemMessage(Component.literal(
				"[OR+] 已准备导入 " + song.notes().size() + " 个音符（轨道 " + song.track()
					+ "，移调 " + (song.transposedBy() >= 0 ? "+" : "") + song.transposedBy()
					+ " 半音，速度档 " + song.tempo() + "）。现在右键打开空白乐谱。")
				.withStyle(ChatFormatting.AQUA));
		}
	}

	/** Arms an auto-mapped multi-track import (one game instrument per mapped part). */
	public static void armMulti(MidiImporter.MultiSong song) {
		List<Job> jobs = new ArrayList<>();
		StringBuilder summary = new StringBuilder();
		int notes = 0;
		for (MidiImporter.Part part : song.parts()) {
			jobs.add(new Job(part.instrument(), part.notes()));
			notes += part.notes().size();
			if (summary.length() > 0) {
				summary.append("、");
			}
			summary.append(MidiImporter.instrumentName(part.instrument()))
				.append(" ").append(part.notes().size()).append(" 音");
		}
		pending = jobs;
		running = false;
		completionTicks = 0;
		actions.clear();
		cursor = 0;
		resetCheckState();
		lastStats = song.stats();
		lastImportName = song.name();
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player != null) {
			minecraft.player.sendSystemMessage(Component.literal(
				"[OR+] 已准备 " + jobs.size() + " 条音轨 / " + notes + " 个音符：" + summary
					+ "。现在右键打开空白乐谱。")
				.withStyle(ChatFormatting.AQUA));
		}
	}

	public static void stop() {
		if (pendingRepair && !running) {
			pendingRepair = false;
			Minecraft minecraft = Minecraft.getInstance();
			send(minecraft, "[OR+] 已取消待续传（导入计划仍保留，可再次续传）。", ChatFormatting.YELLOW);
			return;
		}
		pending = null;
		running = false;
		completionTicks = 0;
		actions.clear();
		cursor = 0;
		resetCheckState();
		lastStats = null;
		lastImportName = "";
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player != null) {
			minecraft.player.sendSystemMessage(Component.literal("[OR+] 乐谱导入已停止")
				.withStyle(ChatFormatting.YELLOW));
		}
	}

	public static String status() {
		if (pendingRepair) {
			return "待续传：打开乐谱后只补缺失音（" + resumeLabel() + "）";
		}
		if (pending != null) {
			int notes = 0;
			for (Job job : pending) {
				notes += job.notes().size();
			}
			return "待打开乐谱：准备导入 " + pending.size() + " 条音轨 / " + notes + " 个音符";
		}
		if (running) {
			return "导入中 " + sentCells + "/" + totalCells + " 音符（" + cursor + "/" + totalActions + " 动作）";
		}
		if (planTotal > 0) {
			String check;
			if (checkPending) {
				check = "等待核对";
			} else if (lastComparison == null) {
				check = "未能读取乐谱";
			} else if (lastComparison.passed()) {
				check = "核对通过";
			} else {
				check = "核对差异 " + lastComparison.problems().size() + " 处";
			}
			return "空闲；上次导入 " + planTotal + " 音，" + check + "（/orqol music verify 复核）";
		}
		return "空闲";
	}

	public static void tick(Minecraft minecraft) {
		if (completionTicks > 0) {
			completionTicks--;
		}
		if (checkPending && !running) {
			if (checkDelay > 0) {
				checkDelay--;
			} else {
				scheduledCheck(minecraft);
			}
		}
		if (completionTicks != 0 && !running) {
			Screen current = minecraft.gui.screen();
			if (current == null || !isComposer(current)) {
				completionTicks = 0;
			}
		}
		if (pendingRepair && !running) {
			Screen screen = minecraft.gui.screen();
			if (screen != null && isComposer(screen)) {
				beginRepair(screen);
			}
			return;
		}
		if (pending != null && !running) {
			Screen screen = minecraft.gui.screen();
			if (screen != null && isComposer(screen)) {
				begin(screen);
			}
			return;
		}
		if (!running) {
			return;
		}
		Screen screen = minecraft.gui.screen();
		boolean composer = screen != null && isComposer(screen);
		if (!composer) {
			if (++offComposerTicks > 60) {
				OrQol.LOGGER.warn("[ORQoL] music import aborted: composer screen disappeared");
				running = false;
				waitingForCell = false;
				actions.clear();
				completionTicks = 0;
			}
			return;
		}
		offComposerTicks = 0;
		if (minecraft.getConnection() == null) {
			running = false;
			waitingForCell = false;
			return;
		}
		if (cooldown > 0) {
			cooldown--;
			return;
		}
		// Wait until the server has redrawn the dialog after the previous action. A tab/page/pitch/
		// length click may be a no-op and never redraw, so those fall through after STALL_LIMIT.
		// A cell click changes the sheet and must redraw; if it does not, wait much longer and then
		// stop instead of sending the next note blindly (that is what loses notes under lag).
		boolean redrawn = screenEpoch != lastEpoch;
		if (!redrawn) {
			stall++;
			int limit = waitingForCell ? CELL_STALL_LIMIT : STALL_LIMIT;
			if (stall < limit) {
				return;
			}
			if (waitingForCell) {
				stopForTimeout(minecraft);
				return;
			}
		}
		if (cursor >= actions.size()) {
			running = false;
			completionTicks = -1;
			if (planTotal == 0) {
				completionMessage = "没有可写入的音符（全部超出音域或 512 格）";
				checkPending = false;
				if (minecraft.player != null) {
					minecraft.player.sendSystemMessage(Component.literal(
						"[OR+] 乐谱导入结束：没有可写入的音符（全部超出音域或 512 格）。")
						.withStyle(ChatFormatting.RED));
				}
				return;
			}
			completionMessage = repairMode ? "续传完成，正在核对乐谱…" : "写入完成，正在核对乐谱…";
			checkPending = true;
			checkDelay = 15;
			checkAttempts = 0;
			compareAttempts = 0;
			stoppedEarly = false;
			waitingForCell = false;
			lastComparison = null;
			lastCheckReadable = false;
			if (minecraft.player != null) {
				minecraft.player.sendSystemMessage(Component.literal(
					"[OR+] " + (repairMode ? "续传完成：" : "乐谱导入完成：") + sentCells
						+ " 个音符，正在核对实际写入结果…")
					.withStyle(ChatFormatting.GREEN));
			}
			return;
		}
		Action action = actions.get(cursor++);
		CompoundTag tag = new CompoundTag();
		tag.putInt("a", action.a);
		tag.putInt("b", action.b);
		minecraft.getConnection().send(new ServerboundCustomClickActionPacket(
			Identifier.parse(action.id), Optional.of(tag)));
		if (action.cell) {
			sentCells++;
		}
		waitingForCell = action.cell;
		lastEpoch = screenEpoch;
		stall = 0;
		cooldown = MIN_INTERVAL_TICKS;
		if (++progressTicks % 20 == 0 && minecraft.player != null) {
			minecraft.player.sendOverlayMessage(Component.literal(
				"[OR+] 乐谱导入 " + sentCells + "/" + totalCells + " 音符"));
		}
	}

	private static void stopForTimeout(Minecraft minecraft) {
		running = false;
		stoppedEarly = true;
		waitingForCell = false;
		completionTicks = -1;
		int seconds = CELL_STALL_LIMIT / 20;
		int total = repairMode ? totalCells : planTotal;
		String action = repairMode ? "续传" : "导入";
		completionMessage = "服务端 " + seconds + " 秒未响应，已停止" + action + "（已发送 "
			+ sentCells + "/" + total + " 音）";
		checkPending = true;
		checkDelay = 20;
		checkAttempts = 0;
		compareAttempts = 0;
		lastComparison = null;
		lastCheckReadable = false;
		if (minecraft.player != null) {
			minecraft.player.sendSystemMessage(Component.literal(
				"[OR+] 服务端 " + seconds + " 秒未响应，已停止" + action + "，避免继续发包丢音（已发送 "
					+ sentCells + "/" + total + " 音）。请用 /orqol music verify 核对已写入部分；"
					+ "未发送的音会显示为缺音。").withStyle(ChatFormatting.RED));
		}
		OrQol.LOGGER.warn("[ORQoL] music {} stopped waiting for redraw at {}/{}",
			action, sentCells, total);
	}

	private static boolean isComposer(Screen screen) {
		if (screen == cachedScreen) {
			return cachedComposer;
		}
		boolean result = false;
		if (screen instanceof DialogScreen<?> dialogScreen) {
			Object raw = readField(dialogScreen, "dialog");
			if (raw instanceof Dialog dialog) {
				for (DialogBody body : dialog.common().body()) {
					if (body instanceof PlainMessage message && hasComposerAction(message.contents())) {
						result = true;
						break;
					}
				}
			}
		}
		cachedScreen = screen;
		cachedComposer = result;
		return result;
	}

	private static boolean hasComposerAction(Component component) {
		ClickEvent event = component.getStyle().getClickEvent();
		if (event instanceof ClickEvent.Custom custom
			&& "originrealms".equals(custom.id().getNamespace())
			&& custom.id().getPath().startsWith("composer/")) {
			return true;
		}
		for (Component child : component.getSiblings()) {
			if (hasComposerAction(child)) {
				return true;
			}
		}
		return false;
	}

	private static void begin(Screen screen) {
		List<Job> jobs = pending;
		pending = null;
		startJobs(jobs, false);
	}

	/** Repair pass: only fill plan notes whose slot is still completely empty. */
	private static void beginRepair(Screen screen) {
		pendingRepair = false;
		Minecraft minecraft = Minecraft.getInstance();
		if (!hasResumePlan()) {
			send(minecraft, "[OR+] 没有可续传的导入记录。", ChatFormatting.YELLOW);
			return;
		}
		SheetCheck.Found found = SheetCheck.find();
		if (found == null) {
			send(minecraft, "[OR+] 读不到乐谱 SheetLines，续传取消。请打开那张乐谱后再试。",
				ChatFormatting.RED);
			return;
		}
		Map<Integer, List<SheetLines.Note>> missing = SheetLines.missingNotes(plan, found.sheet());
		int count = countNotes(missing);
		if (count == 0) {
			send(minecraft, "[OR+] 续传检查：没有空格缺失音；音高/时值差异请按 last-verify.txt 手动改。",
				ChatFormatting.YELLOW);
			return;
		}
		List<Job> jobs = new ArrayList<>();
		for (Map.Entry<Integer, List<SheetLines.Note>> entry : missing.entrySet()) {
			List<MidiImporter.Note> notes = new ArrayList<>();
			for (SheetLines.Note note : entry.getValue()) {
				notes.add(new MidiImporter.Note(note.slot(), note.pitch(), note.length()));
			}
			jobs.add(new Job(entry.getKey(), notes));
		}
		send(minecraft, "[OR+] 开始续传：补 " + count + " 个缺失音（原计划 " + planTotal
			+ " 音），不会重复点已有音…", ChatFormatting.AQUA);
		startJobs(jobs, true);
	}

	private static void startJobs(List<Job> jobs, boolean repair) {
		if (jobs == null || jobs.isEmpty()) {
			return;
		}
		repairMode = repair;
		if (!repair) {
			// Remember what the sheet already contained. Normally this is empty (the importer expects
			// a blank sheet), but keeping the baseline means pre-existing notes are not reported as
			// extras and the actual write can still be checked on a reused sheet.
			SheetCheck.Found before = SheetCheck.findHeld();
			baseline = before == null ? Map.of() : before.sheet().notes();
			baselineRead = before != null;
			sheetTempo = before == null ? -1 : before.sheet().tempo();
			rangeFolds = 0;
			writeFolds = new ArrayList<>();
			chordSkipCount = 0;
		}
		waitingForCell = false;
		stoppedEarly = false;
		List<Action> actions = new ArrayList<>();
		Map<Integer, List<SheetLines.Note>> planned = new TreeMap<>();
		int cells = 0;
		int chordSkips = 0;
		// The server allows at most 4 note starts on the same step, across all instrument tabs.
		Map<Long, Integer> stepStarts = new HashMap<>();
		for (Job job : jobs) {
			boolean drums = job.instrument == 10;
			actions.add(new Action("originrealms:composer/tab", job.instrument, 0, false));
			// Reset every relative control to a known end for this tab. These are idempotent: the
			// server clamps, and a tab switch may have left the previous tab's view in place.
			for (int i = 0; i < 32; i++) {
				actions.add(new Action("originrealms:composer/page", -16, 0, false));
			}
			if (!drums) {
				// 12 steps are enough to clamp at this instrument's highest window from any position.
				for (int i = 0; i < 12; i++) {
					actions.add(new Action("originrealms:composer/pitch", 12, 0, false));
				}
				for (int i = 0; i < 3; i++) {
					actions.add(new Action("originrealms:composer/length", -1, 0, false));
				}
			}
			// Never touch the tempo: on a non-empty sheet the server rescales every stored note when
			// the tempo changes. The import uses whatever tempo the sheet already has.
			int minPitch = MIN_PITCH[job.instrument];
			int maxPitch = MAX_PITCH[job.instrument];
			List<Integer> tops = tops(minPitch, maxPitch);
			int cursorPage = 0;
			int cursorTop = drums ? 0 : maxPitch;
			int cursorLength = 0;
			TreeMap<Group, List<MidiImporter.Note>> groups = new TreeMap<>();
			for (MidiImporter.Note note : job.notes) {
				int page = Math.min(MAX_PAGE_START, (note.slot() / 16) * 16);
				// Drumset notes carry a lane 0..6, not a pitch; no folding or length.
				int pitch;
				if (drums) {
					pitch = Math.max(0, Math.min(6, note.pitch()));
				} else {
					pitch = foldPitch(note.pitch(), minPitch, maxPitch);
					if (!repair && pitch != note.pitch()) {
						rangeFolds++;
						writeFolds.add(new MidiImporter.Alteration("超出该乐器音域，按八度折回",
							job.instrument, note.slot(), note.pitch(), pitch));
					}
				}
				int top = drums ? 0 : windowTop(pitch, tops);
				int length = drums ? 0 : lengthIndex(note.length());
				groups.computeIfAbsent(new Group(page, top, length), key -> new ArrayList<>())
					.add(new MidiImporter.Note(note.slot(), pitch, note.length()));
			}
			for (var entry : groups.entrySet()) {
				Group group = entry.getKey();
				while (cursorPage < group.page) {
					actions.add(new Action("originrealms:composer/page", 16, 0, false));
					cursorPage += 16;
				}
				while (cursorPage > group.page) {
					actions.add(new Action("originrealms:composer/page", -16, 0, false));
					cursorPage -= 16;
				}
				if (!drums && group.top > cursorTop) {
					// Moving upward from the bottom window is not a clean +12 step: the server goes
					// 13 -> 25, while the code would assume 23, leaving all higher windows 2 semitones
					// low. Re-clamp to the top, then walk down exactly.
					for (int i = 0; i < 12; i++) {
						actions.add(new Action("originrealms:composer/pitch", 12, 0, false));
					}
					cursorTop = maxPitch;
				}
				if (!drums) {
					cursorTop = movePitch(actions, cursorTop, group.top);
					while (cursorLength < group.length) {
						actions.add(new Action("originrealms:composer/length", 1, 0, false));
						cursorLength++;
					}
					while (cursorLength > group.length) {
						actions.add(new Action("originrealms:composer/length", -1, 0, false));
						cursorLength--;
					}
				}
				for (MidiImporter.Note note : entry.getValue()) {
					int row = drums ? note.pitch() : group.top - note.pitch();
					int column = note.slot() - group.page;
					int maxRow = drums ? 6 : 13;
					if (row < 0 || row > maxRow || column < 0 || column > 31) {
						continue;
					}
					long step = (long) group.page + column;
					int starts = stepStarts.getOrDefault(step, 0);
					if (starts >= 4) {
						chordSkips++;
						if (!repair && lastStats != null) {
							lastStats.drop("同一格超过 4 个起音（服务端限制）",
								job.instrument, (int) step, note.pitch());
						}
						continue;
					}
					stepStarts.put(step, starts + 1);
					actions.add(new Action("originrealms:composer/cell", row, column, true));
					planned.computeIfAbsent(job.instrument, key -> new ArrayList<>())
						.add(new SheetLines.Note((int) step, note.pitch(), writtenLength(note.length())));
					cells++;
				}
			}
		}

		MusicImport.actions = actions;
		if (!repair) {
			MusicImport.plan = planned;
			planTotal = cells;
			chordSkipCount = chordSkips;
			planLoaded = true;
			writeLastPlan();
		}
		checkPending = false;
		lastComparison = null;
		lastCheckReadable = false;
		totalActions = actions.size();
		totalCells = cells;
		cursor = 0;
		sentCells = 0;
		offComposerTicks = 0;
		progressTicks = 0;
		cooldown = 0;
		stall = 0;
		lastEpoch = screenEpoch - 1;
		running = true;
		OrQol.LOGGER.info("[ORQoL] music {} started: {} tracks, {} notes, {} actions",
			repair ? "repair" : "import", jobs.size(), cells, totalActions);
		if (!repair && Minecraft.getInstance().player != null) {
			String extra = chordSkips > 0 ? "（跳过 " + chordSkips + " 个同格超限音）" : "";
			Minecraft.getInstance().player.sendSystemMessage(Component.literal(
				"[OR+] 开始写入 " + jobs.size() + " 条音轨 / " + cells + " 个音符" + extra + "…")
				.withStyle(ChatFormatting.AQUA));
		}
	}

	private static void resetCheckState() {
		plan = Map.of();
		baseline = Map.of();
		baselineRead = false;
		planTotal = 0;
		sheetTempo = -1;
		rangeFolds = 0;
		writeFolds = new ArrayList<>();
		chordSkipCount = 0;
		checkPending = false;
		checkDelay = 0;
		checkAttempts = 0;
		compareAttempts = 0;
		waitingForCell = false;
		stoppedEarly = false;
		pendingRepair = false;
		repairMode = false;
		lastComparison = null;
		lastCheckReadable = false;
		planLoaded = false;
	}

	private static Path musicConfigDir() {
		return Minecraft.getInstance().gameDirectory.toPath()
			.resolve("config").resolve("orqol-music");
	}

	/** Loads the last full plan from disk so resume survives a game restart. */
	private static void ensurePlanLoaded() {
		if (planLoaded || !plan.isEmpty() || planTotal > 0) {
			return;
		}
		planLoaded = true;
		Path file = musicConfigDir().resolve("last-plan.txt");
		if (!Files.isRegularFile(file)) {
			return;
		}
		try {
			int total = 0;
			String name = "";
			Map<Integer, List<SheetLines.Note>> loaded = new TreeMap<>();
			for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
				String line = raw.trim();
				if (line.isEmpty() || line.startsWith("#")) {
					continue;
				}
				if (line.startsWith("name=")) {
					name = line.substring("name=".length()).trim();
					continue;
				}
				if (line.startsWith("total=")) {
					total = parseInt(line.substring("total=".length()).trim(), 0);
					continue;
				}
				int equals = line.indexOf('=');
				if (equals <= 0) {
					continue;
				}
				int instrument = SheetLines.instrumentIndex(line.substring(0, equals));
				if (instrument < 0) {
					continue;
				}
				for (String token : line.substring(equals + 1).trim().split("\\s+")) {
					int colon = token.indexOf(':');
					int star = token.indexOf('*');
					if (colon <= 0 || star <= colon) {
						continue;
					}
					int slot = parseInt(token.substring(0, colon), -1);
					int pitch = parseInt(token.substring(colon + 1, star), -1);
					int length = parseInt(token.substring(star + 1), -1);
					if (slot < 0 || slot >= 512 || pitch < 0 || pitch > 59
						|| length < 1 || length > 6) {
						continue;
					}
					loaded.computeIfAbsent(instrument, key -> new ArrayList<>())
						.add(new SheetLines.Note(slot, pitch, length));
				}
			}
			if (!loaded.isEmpty()) {
				plan = loaded;
				planTotal = Math.max(total, countNotes(loaded));
				lastImportName = name;
				OrQol.LOGGER.info("[ORQoL] music resume plan loaded: {} notes from {}",
					planTotal, file);
			}
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] could not load music resume plan", e);
		}
	}

	private static void writeLastPlan() {
		try {
			Path dir = musicConfigDir();
			Files.createDirectories(dir);
			StringBuilder out = new StringBuilder(1 << 14);
			out.append("# OR+ last import plan\n");
			out.append("name=").append(lastImportName.replace('\n', ' ').replace('\r', ' ')).append('\n');
			out.append("total=").append(planTotal).append('\n');
			for (Map.Entry<Integer, List<SheetLines.Note>> entry : plan.entrySet()) {
				out.append(SheetLines.instrumentKey(entry.getKey())).append('=');
				for (SheetLines.Note note : entry.getValue()) {
					out.append(note.slot()).append(':').append(note.pitch()).append('*')
						.append(note.length()).append(' ');
				}
				out.append('\n');
			}
			Files.writeString(dir.resolve("last-plan.txt"), out.toString(), StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] could not write music resume plan", e);
		}
	}

	private static int parseInt(String text, int fallback) {
		try {
			return Integer.parseInt(text);
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	/** Runs a few ticks after the last click: the server may still be syncing the sheet item. */
	private static void scheduledCheck(Minecraft minecraft) {
		if (planTotal == 0 || minecraft.player == null) {
			checkPending = false;
			return;
		}
		SheetCheck.Found found = SheetCheck.find();
		boolean composer = minecraft.gui.screen() != null && isComposer(minecraft.gui.screen());
		if (found == null) {
			if (composer && checkAttempts < 20) {
				checkAttempts++;
				checkDelay = 20;
				if (checkAttempts == 3) {
					completionMessage = "乐谱数据尚未同步，关闭界面后自动复核…";
				}
				return;
			}
			if (checkAttempts < 2) {
				checkAttempts++;
				checkDelay = 20;
				return;
			}
			finishCheck(null, null);
			return;
		}
		if (found.sheet().count() == 0 && composer && checkAttempts < 20) {
			// The item may only be synced when the dialog closes; wait instead of reporting every
			// planned note as missing.
			checkAttempts++;
			checkDelay = 20;
			if (checkAttempts == 3) {
				completionMessage = "乐谱数据尚未同步，关闭界面后自动复核…";
			}
			return;
		}
		SheetLines.Comparison comparison = SheetLines.compare(plan, found.sheet(), baseline);
		if (!comparison.passed() && composer && compareAttempts < 2) {
			// The last clicks or the item sync may still be in flight; retry before showing a diff.
			compareAttempts++;
			checkDelay = 20;
			return;
		}
		finishCheck(found, comparison);
	}

	private static void finishCheck(SheetCheck.Found found, SheetLines.Comparison comparison) {
		checkPending = false;
		lastComparison = comparison;
		lastCheckReadable = found != null;
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null) {
			return;
		}
		if (found == null) {
			completionMessage = "已写入 " + planTotal + " 音；未读到乐谱，关闭界面后 /orqol music verify 复核";
			send(minecraft, "[OR+] 已写入 " + planTotal + " 音，但没能读到乐谱数据（SheetLines）。"
				+ "关闭乐谱界面后输入 /orqol music verify 再核对。", ChatFormatting.YELLOW);
			return;
		}
		if (comparison.passed()) {
			if (hasSourceChange()) {
				completionMessage = "写入一致：" + planTotal + " 音全对上；相对 MIDI 有丢弃/折返（详见聊天）";
			} else {
				completionMessage = "核对通过：" + planTotal + " 音全部对上，可以点 Sign";
			}
		} else {
			completionMessage = "核对发现 " + comparison.problems().size() + " 处差异（详见聊天）";
		}
		List<String> lines = reportLines(found, comparison);
		ChatFormatting colour = comparison.passed()
			? (hasSourceChange() ? ChatFormatting.YELLOW : ChatFormatting.GREEN)
			: ChatFormatting.RED;
		for (String line : lines) {
			send(minecraft, line, colour);
		}
		writeReport(found, comparison, lines);
	}

	/** {@code /orqol music verify}: re-read the sheet and compare it with the last import plan. */
	public static int verifyNow() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null) {
			return 0;
		}
		if (planTotal == 0) {
			ensurePlanLoaded();
		}
		if (planTotal == 0) {
			SheetCheck.Found found = SheetCheck.find();
			if (found == null) {
				send(minecraft, "[OR+] 手里/背包里没有读到乐谱（SheetLines）。", ChatFormatting.RED);
				return 0;
			}
			send(minecraft, "[OR+] 读到乐谱：" + SheetLines.describeCounts(found.sheet()) + "（"
				+ found.where() + "）。这次启动没有导入计划，无法和 MIDI 对比。", ChatFormatting.YELLOW);
			return 1;
		}
		SheetCheck.Found found = SheetCheck.find();
		if (found == null) {
			send(minecraft, "[OR+] 没读到乐谱（SheetLines）。请把乐谱拿在主手，或关闭乐谱界面后再试。",
				ChatFormatting.RED);
			return 0;
		}
		SheetLines.Comparison comparison = SheetLines.compare(plan, found.sheet(), baseline);
		finishCheck(found, comparison);
		return 1;
	}

	private static boolean hasSourceChange() {
		return lastStats != null && (!lastStats.drops.isEmpty() || lastStats.pitchFolded > 0
			|| rangeFolds > 0);
	}

	private static String problemKindName(SheetLines.Kind kind) {
		return switch (kind) {
			case MISSING -> "缺音";
			case PITCH -> "音高不符";
			case LENGTH -> "时值不符";
			case EXTRA -> "多音";
		};
	}

	private static String problemWhere(SheetLines.Problem problem) {
		String base = SheetLines.instrumentName(problem.instrument()) + " "
			+ SheetLines.gridLocation(problem.slot());
		if (problem.instrument() == 10) {
			return base + " 鼓件 lane " + problem.pitch();
		}
		return base + " pitch " + problem.pitch() + "（" + SheetLines.noteName(problem.pitch()) + "）";
	}

	private static String problemWhy(SheetLines.Problem problem) {
		return switch (problem.kind()) {
			case MISSING -> stoppedEarly
				? "导入提前停止，这个音可能根本没发出去"
				: "服务端没有存下这个点击（丢包/限速/该格被占用/重画超时）";
			case PITCH -> "同一格里实际存的音高不同：音高窗口/翻页状态偏移，或该音被折到了别的八度";
			case LENGTH -> "音长档位不对：可能是 Short/Medium/Long 没切到位，或被相邻长音覆盖";
			case EXTRA -> problem.preExisting()
				? "导入前乐谱里已有这个音（不是空白谱）"
				: "不在本次导入计划里（可能是服务器/手动多出的音）";
		};
	}

	private static String problemFix(SheetLines.Problem problem) {
		return switch (problem.kind()) {
			case MISSING -> "可解决：重导该段或手动补格；同一位置反复缺，检查该格是否已有音/被长音盖住";
			case PITCH -> "可解决：手动改音高或重导该页；若因乐器音域折返，换乐器/整体移调";
			case LENGTH -> "可解决：手动改音长或重导；同音相邻时把后一个音错开";
			case EXTRA -> problem.preExisting()
				? "可解决：换空白乐谱重导，或删掉这个旧音"
				: "可解决：删掉这个多出的音；反复出现检查是否有残留点击/手动操作";
		};
	}

	private static String dropWhere(MidiImporter.Drop drop) {
		String instrument = drop.instrument() < 0
			? "（单轨，页签由导入命令决定）"
			: SheetLines.instrumentName(drop.instrument());
		if (drop.instrument() == 10) {
			return instrument + " " + SheetLines.gridLocation(drop.slot()) + " 鼓件 lane "
				+ drop.pitch();
		}
		return instrument + " " + SheetLines.gridLocation(drop.slot()) + " pitch " + drop.pitch()
			+ pitchLabel(drop.pitch());
	}

	private static String dropFix(String reason) {
		if (reason.contains("同音高") || reason.contains("重复")) {
			return "改 MIDI：后一个同音错开 ≥1 格或缩短前一个音；mod 重试无法恢复";
		}
		if (reason.contains("4 个起音")) {
			return "改 MIDI/定稿器：拆和弦，或把第 5 个音顺延到下一格";
		}
		if (reason.contains("512")) {
			return "拆谱：这张谱最多 512 格";
		}
		if (reason.contains("C2") || reason.contains("音域") || reason.contains("八度")) {
			return "换音域更合适的乐器，或在定稿器里整体移调/折八度";
		}
		if (reason.contains("鼓")) {
			return "换成 7 个鼓件之一，或删掉不支持的鼓";
		}
		return "按原因调整 MIDI 后重导；当前导入器无法自动补回";
	}

	private static String alterationWhere(MidiImporter.Alteration alteration) {
		String instrument = alteration.instrument() < 0
			? "（单轨）"
			: SheetLines.instrumentName(alteration.instrument());
		if (alteration.instrument() == 10) {
			return instrument + " " + SheetLines.gridLocation(alteration.slot());
		}
		return instrument + " " + SheetLines.gridLocation(alteration.slot()) + " " + alteration.fromPitch()
			+ pitchLabel(alteration.fromPitch()) + " → " + alteration.toPitch()
			+ pitchLabel(alteration.toPitch());
	}

	private static String pitchLabel(int pitch) {
		return pitch >= 0 && pitch <= 59 ? "（" + SheetLines.noteName(pitch) + "）" : "";
	}

	/** Notes that never made it into the plan: source - whole skipped tracks - written, plus the
	 *  per-step 4-note cap that is applied after MidiImporter has already fixed endedNotes. */
	private static int conversionLoss() {
		if (lastStats == null) {
			return chordSkipCount;
		}
		return Math.max(0, lastStats.sourceNotes - lastStats.skippedNotes - lastStats.endedNotes)
			+ chordSkipCount;
	}

	private static int preExistingExtras(SheetLines.Comparison comparison) {
		int total = 0;
		for (SheetLines.Problem problem : comparison.problems()) {
			if (problem.kind() == SheetLines.Kind.EXTRA && problem.preExisting()) {
				total++;
			}
		}
		return total;
	}

	private static List<String> reportLines(SheetCheck.Found found, SheetLines.Comparison comparison) {
		List<String> lines = new ArrayList<>();
		lines.add("[OR+] 乐谱核对：计划 " + comparison.plannedNotes() + " 音，实际 "
			+ comparison.actualNotes() + " 音（" + found.where() + "）。");
		if (repairMode) {
			lines.add("  本次为续传：补 " + totalCells + " 个缺失音（原计划 " + planTotal + " 音）。");
		}
		if (comparison.passed()) {
			lines.add("  写入一致：服务器实际存下的音符与导入计划完全对上。");
		} else {
			lines.add("  写入差异 " + comparison.problems().size() + " 处：缺音 "
				+ comparison.count(SheetLines.Kind.MISSING) + "、音高不符 "
				+ comparison.count(SheetLines.Kind.PITCH) + "、时值不符 "
				+ comparison.count(SheetLines.Kind.LENGTH) + "、多音 "
				+ comparison.count(SheetLines.Kind.EXTRA));
			int limit = Math.min(3, comparison.problems().size());
			for (int i = 0; i < limit; i++) {
				SheetLines.Problem problem = comparison.problems().get(i);
				lines.add("  " + (i + 1) + ") [" + problemKindName(problem.kind()) + "] "
					+ problemWhere(problem));
				lines.add("     原因：" + problemWhy(problem));
				lines.add("     处理：" + problemFix(problem));
			}
			if (comparison.problems().size() > limit) {
				lines.add("  …其余 " + (comparison.problems().size() - limit) + " 处见核对文件");
			}
		}
		if (!baselineRead && !repairMode) {
			lines.add("  注：导入前没读到乐谱内容；若乐谱非空，部分「多音」可能是原有音符。");
		} else if (!baseline.isEmpty()) {
			lines.add("  注意：导入前乐谱已有 " + countNotes(baseline) + " 音（"
				+ describeNotes(baseline) + "），不是空白乐谱；这些音也算多音。");
		}
		if (stoppedEarly) {
			int total = repairMode ? totalCells : planTotal;
			String action = repairMode ? "续传" : "导入";
			lines.add("  注意：服务端超时，" + action + "在已发送 " + sentCells + "/" + total
				+ " 音处停止；未发送的 " + Math.max(0, total - sentCells) + " 音会显示为缺音。");
		}
		if (lastStats != null) {
			int loss = conversionLoss();
			lines.add("  相对 MIDI：源 " + lastStats.sourceNotes + " 音 → 写入 " + lastStats.endedNotes
				+ " 音" + (lastStats.skippedNotes > 0
					? "（整轨跳过 " + lastStats.skippedNotes + " 音）" : "")
				+ "；转换丢弃 " + loss + " 音。");
			if (rangeFolds > 0) {
				lines.add("  写入时另按乐器音域折返 " + rangeFolds + " 音；前 2 个：");
				int limit = Math.min(2, writeFolds.size());
				for (int i = 0; i < limit; i++) {
					MidiImporter.Alteration fold = writeFolds.get(i);
					lines.add("    - " + alterationWhere(fold) + "：" + fold.reason());
					lines.add("      处理：换音域更合适的乐器，或在定稿器里整体移调");
				}
			}
			if (chordSkipCount > 0) {
				lines.add("  同一格超过 4 个起音，跳过 " + chordSkipCount + " 音（服务端限制）。");
			}
			if (sheetTempo > 0 && lastStats.tempo > 0 && sheetTempo != lastStats.tempo) {
				lines.add("  速度档：乐谱 " + sheetTempo + "，MIDI 推荐 " + lastStats.tempo
					+ "（导入器不改速度档，实际播放速度会与 MIDI 不同；空白谱可在导入前手动改）。");
			}
			if (loss > 0) {
				lines.add("  转换丢弃是导入前就发生的，重试补不回来；前 2 个：");
				int limit = Math.min(2, lastStats.drops.size());
				for (int i = 0; i < limit; i++) {
					MidiImporter.Drop drop = lastStats.drops.get(i);
					lines.add("    - " + dropWhere(drop) + "：" + drop.reason());
					lines.add("      处理：" + dropFix(drop.reason()));
				}
				if (loss > limit) {
					lines.add("    …其余 " + (loss - limit) + " 音见核对文件");
				}
			}
		}
		lines.add("  详细分析：config/orqol-music/last-verify.txt");
		return lines;
	}

	private static void writeReport(SheetCheck.Found found, SheetLines.Comparison comparison,
			List<String> chatLines) {
		StringBuilder out = new StringBuilder(1 << 15);
		out.append("OR+ 乐谱导入分析 ").append(java.time.LocalDateTime.now()).append('\n');
		out.append("读取位置：").append(found.where()).append('\n');
		out.append("乐谱速度档：").append(found.sheet().tempo()).append("（导入开始时 ")
			.append(sheetTempo).append("）\n");
		out.append("计划 ").append(comparison.plannedNotes()).append(" 音；实际 ")
			.append(comparison.actualNotes()).append(" 音\n");
		if (repairMode) {
			out.append("本次为续传：补 ").append(totalCells).append(" 个缺失音（原计划 ")
				.append(planTotal).append(" 音）\n");
		}
		if (stoppedEarly) {
			int total = repairMode ? totalCells : planTotal;
			String action = repairMode ? "续传" : "导入";
			out.append("导入提前停止：").append(action).append("已发送 ").append(sentCells).append("/")
				.append(total).append(" 音（服务端超时）\n");
		}
		out.append("结果：").append(comparison.passed() ? "写入一致" : "差异 " + comparison.problems().size() + " 处");
		if (comparison.passed() && hasSourceChange()) {
			out.append("（相对 MIDI 有丢弃/折返，见下）");
		}
		out.append("\n");
		if (!baseline.isEmpty()) {
			out.append("导入前已有：").append(countNotes(baseline)).append(" 音（")
				.append(describeNotes(baseline)).append("）\n");
		} else if (!baselineRead && !repairMode) {
			out.append("导入前已有：未读到（若乐谱非空，多音可能来自原有音符）\n");
		}
		out.append('\n');

		int loss = conversionLoss();
		int preExisting = preExistingExtras(comparison);
		out.append("结论：\n");
		out.append("- 写入差异：").append(comparison.problems().size()).append(" 处（缺音 ")
			.append(comparison.count(SheetLines.Kind.MISSING)).append("、音高 ")
			.append(comparison.count(SheetLines.Kind.PITCH)).append("、时值 ")
			.append(comparison.count(SheetLines.Kind.LENGTH)).append("、多音 ")
			.append(comparison.count(SheetLines.Kind.EXTRA));
		if (preExisting > 0) {
			out.append("；其中导入前已有 ").append(preExisting).append(" 处");
		}
		out.append("）\n");
		if (lastStats != null) {
			out.append("- MIDI 转换丢弃：").append(loss).append(" 音（源 ")
				.append(lastStats.sourceNotes).append("，整轨跳过 ").append(lastStats.skippedNotes)
				.append("，写入 ").append(lastStats.endedNotes).append("）\n");
			out.append("- 音高折返：").append(lastStats.pitchFolded).append(" 音")
				.append(rangeFolds > 0 ? "（写入时再折 " + rangeFolds + " 音）" : "").append('\n');
			if (sheetTempo > 0 && lastStats.tempo > 0 && sheetTempo != lastStats.tempo) {
				out.append("- 速度档：乐谱 ").append(sheetTempo).append("，MIDI 推荐 ")
					.append(lastStats.tempo).append("（导入器不改 tempo）\n");
			}
		} else {
			out.append("- MIDI 转换统计：本次启动没有原始转换数据（续传只补缺失音）\n");
		}
		out.append('\n');
		out.append("怎么处理：\n");
		out.append("- 缺音/音高/时值/多音：先 /orqol music verify 复核，再重导该段或手动改。\n");
		out.append("- 转换丢弃：mod 重试补不回来，需要改 MIDI（同音错开、拆和弦、拆谱、换乐器）后重导。\n");
		out.append("- 速度档：空白谱导入前把速度档改成推荐值。\n\n");

		out.append("写入差异明细（").append(comparison.problems().size()).append(" 处）：\n");
		int problemLimit = Math.min(300, comparison.problems().size());
		for (int i = 0; i < problemLimit; i++) {
			SheetLines.Problem problem = comparison.problems().get(i);
			out.append(i + 1).append(". [").append(problemKindName(problem.kind())).append("] ")
				.append(problemWhere(problem)).append('\n');
			out.append("   原因：").append(problemWhy(problem)).append('\n');
			out.append("   处理：").append(problemFix(problem)).append('\n');
			out.append("   原始：").append(problem.describe()).append('\n');
		}
		if (comparison.problems().size() > problemLimit) {
			out.append("…其余 ").append(comparison.problems().size() - problemLimit).append(" 处省略\n");
		}
		out.append('\n');

		if (lastStats != null) {
			out.append("MIDI→谱面丢弃明细（共 ").append(loss).append(" 音，列出 ")
				.append(lastStats.drops.size()).append(" 条）：\n");
			for (int i = 0; i < lastStats.drops.size(); i++) {
				MidiImporter.Drop drop = lastStats.drops.get(i);
				out.append(i + 1).append(". ").append(dropWhere(drop)).append('\n');
				out.append("   原因：").append(drop.reason()).append('\n');
				out.append("   处理：").append(dropFix(drop.reason())).append('\n');
			}
			out.append('\n');
			out.append("音高折返明细（").append(lastStats.alterations.size()).append(" 条）：\n");
			for (int i = 0; i < lastStats.alterations.size(); i++) {
				MidiImporter.Alteration alteration = lastStats.alterations.get(i);
				out.append(i + 1).append(". ").append(alterationWhere(alteration)).append('\n');
				out.append("   原因：").append(alteration.reason()).append('\n');
				out.append("   处理：换音域更合适的乐器，或在定稿器里整体移调/折八度\n");
			}
			out.append('\n');
		}
		if (!writeFolds.isEmpty()) {
			out.append("写入时乐器音域折返明细（").append(writeFolds.size()).append(" 条）：\n");
			for (int i = 0; i < writeFolds.size(); i++) {
				MidiImporter.Alteration fold = writeFolds.get(i);
				out.append(i + 1).append(". ").append(alterationWhere(fold)).append('\n');
				out.append("   原因：").append(fold.reason()).append('\n');
				out.append("   处理：换音域更合适的乐器，或在定稿器里整体移调/折八度\n");
			}
			out.append('\n');
		}
		out.append("实际各页签：").append(SheetLines.describeCounts(found.sheet())).append("\n\n");
		out.append("聊天摘要：\n");
		for (String line : chatLines) {
			out.append(line).append('\n');
		}
		try {
			Path dir = Minecraft.getInstance().gameDirectory.toPath()
				.resolve("config").resolve("orqol-music");
			Files.createDirectories(dir);
			Files.writeString(dir.resolve("last-verify.txt"), out.toString(), StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] could not write music verify report", e);
		}
	}

	private static void send(Minecraft minecraft, String text, ChatFormatting color) {
		if (minecraft.player != null) {
			minecraft.player.sendSystemMessage(Component.literal(text).withStyle(color));
		}
	}

	private static int countNotes(Map<Integer, List<SheetLines.Note>> notes) {
		int total = 0;
		for (List<SheetLines.Note> list : notes.values()) {
			total += list.size();
		}
		return total;
	}

	private static String describeNotes(Map<Integer, List<SheetLines.Note>> notes) {
		StringBuilder out = new StringBuilder();
		for (Map.Entry<Integer, List<SheetLines.Note>> entry : notes.entrySet()) {
			if (entry.getValue().isEmpty()) {
				continue;
			}
			if (out.length() > 0) {
				out.append("、");
			}
			out.append(SheetLines.instrumentName(entry.getKey())).append(" ")
				.append(entry.getValue().size());
		}
		return out.length() == 0 ? "0 音" : out.toString();
	}

	private static int movePitch(List<Action> actions, int current, int target) {
		if (target == current) {
			return current;
		}
		int delta = target - current;
		int steps = (Math.abs(delta) + 11) / 12;
		int direction = Integer.signum(delta);
		for (int i = 0; i < steps; i++) {
			actions.add(new Action("originrealms:composer/pitch", 12 * direction, 0, false));
		}
		// The bottom window clamps to 13 (C#3) instead of 11.
		return target;
	}

	private static List<Integer> tops(int minPitch, int maxPitch) {
		List<Integer> result = new ArrayList<>();
		result.add(maxPitch);
		int bottom = Math.min(maxPitch, minPitch + 13);
		int top = maxPitch;
		while (top > bottom) {
			int next = top - 12;
			if (next < bottom) {
				next = bottom;
			}
			result.add(next);
			top = next;
		}
		return result;
	}

	private static int foldPitch(int pitch, int minPitch, int maxPitch) {
		while (pitch < minPitch) {
			pitch += 12;
		}
		while (pitch > maxPitch) {
			pitch -= 12;
		}
		return Math.max(minPitch, Math.min(maxPitch, pitch));
	}

	private static int windowTop(int pitch, List<Integer> tops) {
		// Tops are stored high to low; walk from the bottom so the first window that contains
		// the pitch is the lowest reachable one.
		for (int i = tops.size() - 1; i >= 0; i--) {
			int top = tops.get(i);
			if (pitch <= top && pitch >= top - 13) {
				return top;
			}
		}
		return tops.get(tops.size() - 1);
	}

	/** Note length in slots (1/2/6) → the composer's three-step index (Short/Medium/Long). */
	private static int lengthIndex(int slots) {
		if (slots <= 1) {
			return 0;
		}
		if (slots <= 2) {
			return 1;
		}
		return 2;
	}

	/** What the server will store after the length button is set; used for the verification plan. */
	private static int writtenLength(int slots) {
		return switch (lengthIndex(slots)) {
			case 0 -> 1;
			case 1 -> 2;
			default -> 6;
		};
	}

	private static Object readField(Object target, String name) {
		for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
			try {
				Field field = type.getDeclaredField(name);
				field.setAccessible(true);
				return field.get(target);
			} catch (NoSuchFieldException ignored) {
				// keep walking up
			} catch (ReflectiveOperationException e) {
				return null;
			}
		}
		return null;
	}

	private record Action(String id, int a, int b, boolean cell) {
	}

	private record Group(int page, int top, int length) implements Comparable<Group> {
		@Override
		public int compareTo(Group other) {
			int result = Integer.compare(page, other.page);
			if (result != 0) {
				return result;
			}
			result = Integer.compare(other.top, top);
			if (result != 0) {
				return result;
			}
			return Integer.compare(length, other.length);
		}
	}
}
