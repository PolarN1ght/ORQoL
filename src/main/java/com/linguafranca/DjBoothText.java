package com.linguafranca;

import com.orqol.mixin.DialogScreenAccessor;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.dialog.body.PlainMessage;

/** DJ Booth and the sheet editor share a font, but not the meanings of their labels. */
public final class DjBoothText {
    private DjBoothText() {}

    private static final Map<String, String> TRACKS = Map.of(
        "kick", "底鼓", "clap", "拍手", "hat", "踩镲", "bass", "贝斯",
        "pads", "铺底", "lead", "主音", "vox", "人声", "fx", "音效");
    private static final Map<String, String> CONTROLS = Map.ofEntries(
        Map.entry("dj booth", "DJ 台"), Map.entry("lo-fi", "低保真"), Map.entry("lofi", "低保真"),
        Map.entry("house", "浩室"), Map.entry("chiptune", "芯片音乐"), Map.entry("funk", "放克"),
        Map.entry("edm", "电音"), Map.entry("dubstep", "回响贝斯"), Map.entry("hip-hop", "嘻哈"),
        Map.entry("hip hop", "嘻哈"), Map.entry("tempo", "速度"), Map.entry("swing", "摇摆度"),
        Map.entry("key", "调性"), Map.entry("tool", "工具"), Map.entry("note", "音符"),
        Map.entry("loop", "循环"), Map.entry("end", "终止"), Map.entry("on", "开"), Map.entry("off", "关"),
        Map.entry("play", "播放"), Map.entry("pause", "暂停"), Map.entry("stop", "停止"),
        Map.entry("save", "保存"), Map.entry("copy", "复制"), Map.entry("paste", "粘贴"),
        Map.entry("clear", "清空"), Map.entry("delete", "删除"), Map.entry("erase", "擦除"));
    private static final Pattern BAR = Pattern.compile("(?i)bar\\s*(\\d+)(?:\\s*/\\s*(\\d+))?");
    private static final Pattern KEY = Pattern.compile("(?i)([a-g][#b]?)\\s*(min(?:or)?|maj(?:or)?)");
    private static WeakReference<DialogScreen<?>> last = new WeakReference<>(null);
    private static boolean lastWasDj;

    // Only in minecraft:dialogs/composer. The same PUA values are reused by unrelated fonts.
    // Server pack 0f0e5e04: dj_cell*, dj_label*, dj_mark/clip/playhead and dj_loop/end/off/close.
    static boolean isGrid(int cp) {
        return (cp >= 0xe180 && cp <= 0xe18e) || (cp >= 0xe190 && cp <= 0xe192)
            || (cp >= 0xe19d && cp <= 0xe19f) || (cp >= 0xe460 && cp <= 0xe46e);
    }

    public static boolean isPanel(Component component) {
        return component.visit((style, text) -> {
            if (DialogOverlay.isComposerFont(style.getFont())) {
                for (int i = 0; i < text.length(); i++) {
                    if (isGrid(text.charAt(i))) return Optional.of(true);
                }
            }
            return Optional.<Boolean>empty();
        }, Style.EMPTY).orElse(false);
    }

    // The genre row and the footer have no cells. Check the entire body once per immutable dialog.
    static boolean active(DialogScreen<?> screen) {
        if (last.get() == screen) return lastWasDj;
        boolean dj = false;
        if (screen instanceof DialogScreenAccessor accessor) {
            for (var body : accessor.orqol$dialog().common().body()) {
                if (body instanceof PlainMessage message && isPanel(message.contents())) {
                    dj = true;
                    break;
                }
            }
        }
        last = new WeakReference<>(screen);
        lastWasDj = dj;
        return dj;
    }

    static boolean isTrack(String text) {
        return TRACKS.containsKey(text.toLowerCase(Locale.ROOT));
    }

    // The general dialog filter requires three consecutive letters. Only retain these extra
    // candidates for the composer parser; deciding whether to draw them still requires the DJ page.
    static boolean shortLabel(String text) {
        return "FX".equalsIgnoreCase(text) || "Lo-Fi".equalsIgnoreCase(text) || "On".equalsIgnoreCase(text);
    }

    static String label(String text) {
        String lower = text.trim().toLowerCase(Locale.ROOT);
        String zh = TRACKS.get(lower);
        if (zh == null) zh = CONTROLS.get(lower);
        if (zh != null) return zh;
        Matcher bar = BAR.matcher(lower);
        if (bar.matches()) {
            return "第 " + bar.group(1) + (bar.group(2) == null ? "" : "/" + bar.group(2)) + " 小节";
        }
        Matcher key = KEY.matcher(lower);
        if (key.matches()) {
            return Character.toUpperCase(lower.charAt(0)) + key.group(1).substring(1)
                + (key.group(2).startsWith("min") ? "小调" : "大调");
        }
        return null;
    }

    private static final Map<String, String> HELP = Map.of(
        "DJ Booth", "DJ 台",
        "Pick a tool, then click the grid.", "选择工具，再点击网格。",
        "Loops repeat until the next tile in their", "循环片段会重复播放，直到遇到",
        "track, or to the end of the song.", "同轨的下一个格子或乐曲结束。",
        "End stops a loop early.", "用「终止」可提前结束循环。",
        "Click a loop to open it, or a note to", "点击循环片段可打开它，",
        "remove it.", "点击音符可将其移除。",
        "Save keeps the song in this booth.", "点击「保存」将乐曲存入这台 DJ 台。",
        "Use a Blank Music Disc on the booth to", "对 DJ 台使用空白音乐唱片，",
        "record the song.", "即可录下这首乐曲。");

    /** Dedicated help hover. Keep the original title/body colours and all server line breaks. */
    public static Component help(Component input, String raw) {
        if (!raw.startsWith("DJ Booth\nPick a tool, then click the grid.")) return null;
        String[] lines = raw.split("\n", -1);
        for (String line : lines) if (!line.isEmpty() && !HELP.containsKey(line)) return null;
        var runs = input.toFlatList();
        if (runs.isEmpty()) return null;
        MutableComponent out = Component.empty();
        int run = 0, start = 0, offset = 0;
        for (int i = 0; i < lines.length; i++) {
            while (run + 1 < runs.size() && start + runs.get(run).getString().length() <= offset) {
                start += runs.get(run++).getString().length();
            }
            String line = lines[i];
            out.append(Component.literal((i == 0 ? "" : "\n") + HELP.getOrDefault(line, line))
                .setStyle(runs.get(run).getStyle()));
            offset += line.length() + 1;
        }
        return out;
    }
}
