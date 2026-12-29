package com.linguafranca;

import com.linguafranca.core.Normalizer;
import com.linguafranca.mixin.WynnDialogueTextRendererAccessor;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.TextAlignment;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * 翻译 MC 26.4 服务端 {@link DialogScreen}（如 Origin Realms 乐谱作曲台 {@code minecraft:dialogs/composer}、
 * 宠物界面/花生宠物店 {@code minecraft:dialogs/pets} 以及通用弹窗组件 {@code minecraft:dialogs/kit}）：
 * <ul>
 *   <li>解码各弹窗字体中的 PUA 映射 ASCII 文本条，通过 {@link WynnDialogueInlineMaskStyle}
 *       零偏移掩码并用 {@code minecraft:default} 按原 {@code ascent} 与中心点重绘中文，保留全部点击热区、
 *       按钮底图、音高标签（{@code C#5..C4}）与节拍页码（{@code 1-32}）；</li>
 *   <li>{@code dialogs/composer} 内仅按严格白名单 {@code DIALOG_TERMS} 翻译已确认的乐器标题与控件按钮，
 *       绝不把架子鼓组件行标签（{@code Splash / Crash / Hi-Hat / F. Tom / R. Tom / Snare / Kick}）、
 *       采样/音效名称或玩家曲目名丢给通用缓存或机器翻译，避免错译与撑爆窄列；</li>
 *   <li>{@code dialogs/pets} 与 {@code dialogs/kit} 优先命中专用白名单，并支持本地词库与 HUD 异步补翻（同时保护玩家 ID）；</li>
 *   <li>在 {@link DialogScreen} 中同步翻译底部按钮（如 {@code Sign → 署名}、{@code Done → 完成}）与纯文本说明行；</li>
 *   <li>上下文专用词表隔离 {@code Sign → 署名}、{@code Fast → 快速}，不覆盖原版 {@code Sign → 告示牌} 与 {@code Fast → 流畅}。</li>
 * </ul>
 */
public final class DialogOverlay {
    private static final FontDescription DEFAULT_FONT =
            new FontDescription.Resource(Identifier.withDefaultNamespace("default"));
    private static final String COMPOSER_FONT_PATH = "dialogs/composer";
    private static final String PETS_FONT_PATH = "dialogs/pets";
    private static final String KIT_FONT_PATH = "dialogs/kit";
    private static final int VANILLA_ASCENT = 7;
    private static final int STRIP_LEN = 94; // ASCII 0x21 ('!') .. 0x7E ('~')
    private static final int PETS_STRIP_STRIDE = 0x60;
    private static final int PETS_STRIP_COUNT = 9;
    private static final TextStrip[] PETS_PLAIN_STRIPS = buildPetsStrips(0xE200, 6, false);
    private static final TextStrip[] PETS_SHADOW_STRIPS = buildPetsStrips(0xE600, 7, true);
    private static final TextStrip KIT_LABEL_STRIP = new TextStrip(DialogFont.KIT, 0xE021, 6, false);

    private static final float MIN_KERNING_GAP_PX = -2.5f;
    private static final float SPACE_INSERT_GAP_PX = 2.0f;
    private static final float MAX_WORD_GAP_PX = 6.5f;
    private static final float MAX_GLYPH_ADVANCE = 11.0f;
    private static final int MAX_PARSE_CACHE = 32;
    private static final Pattern COMPOSER_VOL_PATTERN =
            Pattern.compile("^vol(?:ume)?\\s+(\\d+%?)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMPOSER_FADE_PATTERN =
            Pattern.compile("^fade\\s+([+-]?\\d+(?:\\.\\d+)?)(%|s|b)?$", Pattern.CASE_INSENSITIVE);

    /** 仅作用于 DialogScreen / 作曲台语境的专用译名，避免污染原版物品/画质术语。 */
    private static final Map<String, String> DIALOG_TERMS = Map.ofEntries(
            // 21 种 Origin Realms 乐器
            Map.entry("grand piano", "三角钢琴"),
            Map.entry("electric bass", "电音贝斯"),
            Map.entry("upright bass", "立式贝斯"),
            Map.entry("cello", "大提琴"),
            Map.entry("clarinet", "单簧管"),
            Map.entry("xylophone", "木琴"),
            Map.entry("banjo", "班卓琴"),
            Map.entry("keyboard piano", "键盘钢琴"),
            Map.entry("organ", "管风琴"),
            Map.entry("guitar", "吉他"),
            Map.entry("acoustic guitar", "木吉他"),
            Map.entry("electric guitar", "电吉他"),
            Map.entry("lute", "鲁特琴"),
            Map.entry("lyre", "里拉琴"),
            Map.entry("saxophone", "萨克斯"),
            Map.entry("tuba", "大号"),
            Map.entry("accordion", "手风琴"),
            Map.entry("drumset", "架子鼓"),
            Map.entry("drum set", "架子鼓"),
            Map.entry("violin", "小提琴"),
            Map.entry("flute", "长笛"),
            Map.entry("trumpet", "小号"),
            Map.entry("microphone", "麦克风"),
            Map.entry("jingle bell", "圣诞铃铛"),
            Map.entry("jingle bells", "圣诞铃铛"),
            Map.entry("otamatone", "电音蝌蚪"),
            Map.entry("otomatone", "电音蝌蚪"),
            Map.entry("dj booth", "打碟台"),
            // 作曲台控件、速度与音符长度档位
            Map.entry("play", "播放"),
            Map.entry("playing", "播放中"),
            Map.entry("stop", "停止"),
            Map.entry("stopped", "已停止"),
            Map.entry("pause", "暂停"),
            Map.entry("paused", "已暂停"),
            Map.entry("resume", "继续"),
            Map.entry("continue", "继续"),
            Map.entry("loop", "循环"),
            Map.entry("loading", "加载中"),
            Map.entry("saving", "保存中"),
            Map.entry("saved", "已保存"),
            Map.entry("tempo", "速度"),
            Map.entry("tempo (bpm)", "速度（BPM）"),
            Map.entry("varies", "可变"),
            Map.entry("sheet", "谱页"),
            Map.entry("by", "作者"),
            Map.entry("very slow", "极慢"),
            Map.entry("slow", "慢速"),
            Map.entry("medium", "中等"),
            Map.entry("normal", "正常"),
            Map.entry("fast", "快速"),
            Map.entry("very fast", "极快"),
            Map.entry("slower", "更慢"),
            Map.entry("faster", "更快"),
            Map.entry("octave", "八度"),
            Map.entry("range", "音域"),
            Map.entry("range: low", "音域：低"),
            Map.entry("range: high", "音域：高"),
            Map.entry("range: mid", "音域：中"),
            Map.entry("range: medium", "音域：中"),
            Map.entry("range: auto", "音域：自动"),
            Map.entry("voice: low", "人声：低"),
            Map.entry("voice: high", "人声：高"),
            Map.entry("voice: male", "人声：男"),
            Map.entry("voice: female", "人声：女"),
            Map.entry("note length", "音符长度"),
            Map.entry("quick", "极短"),
            Map.entry("very short", "极短"),
            Map.entry("short", "短"),
            Map.entry("long", "长"),
            Map.entry("very long", "极长"),
            Map.entry("extra long", "超长"),
            Map.entry("clear", "清空"),
            Map.entry("clear page", "清空本页"),
            Map.entry("clear all", "全部清空"),
            Map.entry("clear track", "清空音轨"),
            Map.entry("mute", "静音"),
            Map.entry("unmute", "取消静音"),
            Map.entry("muted", "已静音"),
            Map.entry("undo", "撤销"),
            Map.entry("redo", "重做"),
            Map.entry("copy", "复制"),
            Map.entry("copy notes", "复制音符"),
            Map.entry("paste", "粘贴"),
            Map.entry("delete", "删除"),
            Map.entry("reset", "重置"),
            Map.entry("export", "导出"),
            Map.entry("import", "导入"),
            Map.entry("volume", "音量"),
            Map.entry("fade", "淡出"),
            Map.entry("fade out", "淡出"),
            Map.entry("fade in", "淡入"),
            Map.entry("no fade", "无淡出"),
            Map.entry("fade off", "无淡出"),
            Map.entry("fade on", "开启淡出"),
            Map.entry("cancel fade", "取消淡出"),
            Map.entry("clear fade", "清除淡出"),
            Map.entry("pick end", "点选终点"),
            Map.entry("select end", "点选终点"),
            Map.entry("click end", "点选终点"),
            Map.entry("tracks", "音轨"),
            Map.entry("track", "音轨"),
            Map.entry("pages", "页数"),
            Map.entry("page", "页"),
            Map.entry("add page", "添加页"),
            Map.entry("remove page", "删除页"),
            Map.entry("delete page", "删除页"),
            Map.entry("preview", "试听"),
            Map.entry("settings", "设置"),
            Map.entry("instruments", "乐器"),
            Map.entry("instrument", "乐器"),
            Map.entry("transpose", "移调"),
            Map.entry("shift up", "升调"),
            Map.entry("shift down", "降调"),
            Map.entry("metronome", "节拍器"),
            Map.entry("music sheet", "乐谱"),
            Map.entry("blank music sheet", "空白乐谱"),
            Map.entry("songbook", "歌本"),
            Map.entry("composer", "作曲台"),
            Map.entry("dj turntable", "打碟机"),
            Map.entry("turntable", "打碟机"),
            Map.entry("soundboard", "音效板"),
            // DialogScreen / 已署名乐谱与歌本常见按钮（Sign 在此处是“署名”，不是“告示牌”）
            Map.entry("sign", "署名"),
            Map.entry("signed by", "署名作者"),
            Map.entry("unsign", "取消署名"),
            Map.entry("sign and close", "署名并关闭"),
            Map.entry("sign sheet", "签署乐谱"),
            Map.entry("sign music sheet", "签署乐谱"),
            Map.entry("song title", "歌曲标题"),
            Map.entry("sheet title", "乐谱标题"),
            Map.entry("enter title", "输入标题"),
            Map.entry("report", "举报"),
            Map.entry("reported", "已举报"),
            Map.entry("report sheet", "举报乐谱"),
            Map.entry("report music sheet", "举报乐谱"),
            Map.entry("submit", "提交"),
            Map.entry("submitted", "已提交"),
            Map.entry("read only", "只读"),
            Map.entry("read-only", "只读"),
            Map.entry("clone", "复制"),
            Map.entry("play all", "全部播放"),
            Map.entry("stop all", "全部停止"),
            Map.entry("shuffle", "随机播放"),
            Map.entry("repeat", "重复播放"),
            Map.entry("add", "添加"),
            Map.entry("remove", "移除"),
            Map.entry("move up", "上移"),
            Map.entry("move down", "下移"),
            Map.entry("select", "选择"),
            Map.entry("selected", "已选择"),
            Map.entry("no songs", "暂无曲目"),
            Map.entry("add song", "添加曲目"),
            Map.entry("remove song", "移除曲目"),
            Map.entry("packs", "音源包"),
            Map.entry("pack", "音源包"),
            Map.entry("samples", "采样"),
            Map.entry("clips", "片段"),
            Map.entry("record", "录制"),
            Map.entry("recording", "录制中"),
            Map.entry("library", "曲库"),
            Map.entry("done", "完成"),
            Map.entry("cancel", "取消"),
            Map.entry("discard", "放弃"),
            Map.entry("confirm", "确认"),
            Map.entry("sure", "确定"),
            Map.entry("are you sure", "确定吗"),
            Map.entry("save", "保存"),
            Map.entry("close", "关闭"),
            Map.entry("back", "返回"),
            Map.entry("next", "下一页"),
            Map.entry("previous", "上一页"),
            Map.entry("rename", "重命名"),
            Map.entry("duplicate", "复制"),
            Map.entry("title", "标题"),
            Map.entry("author", "作者"),
            Map.entry("help", "帮助"),
            // 宠物系统（dialogs/pets）与花生宠物店（Peanut's Pet Shop）常用按钮与状态
            Map.entry("pets", "宠物"),
            Map.entry("my pets", "我的宠物"),
            Map.entry("your pets", "你的宠物"),
            Map.entry("back to your pets", "返回你的宠物"),
            Map.entry("pet shop", "宠物商店"),
            Map.entry("peanut", "花生"),
            Map.entry("peanut's", "花生宠物店"),
            Map.entry("peanut's pets", "花生宠物店"),
            Map.entry("peanut's pet shop", "花生宠物店"),
            Map.entry("price", "价格"),
            Map.entry("cost", "花费"),
            Map.entry("you have", "你有"),
            Map.entry("balance", "余额"),
            Map.entry("heal all", "全部治疗"),
            Map.entry("all healthy", "全部健康"),
            Map.entry("healthy", "健康"),
            Map.entry("summon", "召唤"),
            Map.entry("dismiss", "收起"),
            Map.entry("put away", "收起"),
            Map.entry("follow", "跟随"),
            Map.entry("following", "跟随中"),
            Map.entry("stay", "待命"),
            Map.entry("staying", "待命中"),
            Map.entry("away", "已收起"),
            Map.entry("fainted", "已昏迷"),
            Map.entry("dead", "已阵亡"),
            Map.entry("revive", "复活"),
            Map.entry("heal", "治疗"),
            Map.entry("to bed", "回窝"),
            Map.entry("send to bed", "送回窝"),
            Map.entry("set bed", "设窝"),
            Map.entry("pet bed", "宠物窝"),
            Map.entry("release", "放生"),
            Map.entry("skin", "皮肤"),
            Map.entry("skins", "皮肤"),
            Map.entry("finish", "炫彩"),
            Map.entry("finishes", "炫彩"),
            Map.entry("equip", "装备"),
            Map.entry("equipped", "已装备"),
            Map.entry("unequip", "卸下"),
            Map.entry("adopt", "领养"),
            Map.entry("buy", "购买"),
            Map.entry("purchase", "购买"),
            Map.entry("sell", "出售"),
            Map.entry("unlock", "解锁"),
            Map.entry("locked", "未解锁"),
            Map.entry("unlocked", "已解锁"),
            Map.entry("upgrade", "升级"),
            Map.entry("level", "等级"),
            Map.entry("health", "生命值"),
            Map.entry("mood", "心情"),
            Map.entry("status", "状态"),
            Map.entry("actions", "操作"),
            Map.entry("details", "详情"),
            Map.entry("manage", "管理"),
            Map.entry("tokens", "代币"),
            Map.entry("pet tokens", "宠物代币"),
            Map.entry("pet token", "宠物代币"),
            Map.entry("pet slots", "宠物槽位"),
            Map.entry("pet slot", "宠物槽位"),
            Map.entry("owned", "已拥有"),
            Map.entry("not owned", "未拥有"),
            Map.entry("insufficient rubies", "红宝石不足"),
            Map.entry("not enough rubies", "红宝石不足"),
            Map.entry("refresh", "刷新"),
            Map.entry("reroll", "重抽"),
            Map.entry("empty", "空"),
            Map.entry("none", "无")
    );

    /** 打击乐/音序器行标签：即便以纯文本独立出现在 DialogScreen 中也保持原英文，绝不机翻成“水花/崩溃/陷阱/踢出”。 */
    private static final Set<String> COMPOSER_PROTECTED_LABELS = Set.of(
            "splash", "crash", "hi-hat", "hihat", "hi hat",
            "f. tom", "r. tom", "floor tom", "rack tom", "tom",
            "snare", "kick", "ride", "rim", "rimshot",
            "clap", "cowbell", "shaker", "cymbal", "percussion"
    );

    private static final ThreadLocal<Integer> RENDERING_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final Map<FormattedCharSequence, ParsedComposer> PARSE_CACHE = new IdentityHashMap<>();
    /** 追踪当前帧作曲台右侧控件标题位置，以区分 Note Length 下的 Medium（中）与 Tempo 下的 Medium（中速）。 */
    private static final float SECTION_MAX_DX = 32.0f;
    private static final int SECTION_MIN_DY = 4;
    private static final int SECTION_MAX_DY = 36;
    private static int lastComposerDrawY = Integer.MIN_VALUE;
    private static float lastNoteLengthCenterX = Float.NaN;
    private static int lastNoteLengthY = Integer.MIN_VALUE;
    private static float lastTempoCenterX = Float.NaN;
    private static int lastTempoY = Integer.MIN_VALUE;

    private DialogOverlay() {
    }

    /**
     * 拦截 {@code GuiGraphicsExtractor$RenderingTextCollector.accept}。
     * 仅在当前屏幕为 {@link DialogScreen} 时工作，对其余界面几乎零开销。
     */
    public static boolean tryRenderDialogText(
            ActiveTextCollector collector,
            TextAlignment align,
            int x,
            int y,
            ActiveTextCollector.Parameters params,
            FormattedCharSequence seq
    ) {
        if (RENDERING_DEPTH.get() > 0 || collector == null || seq == null || params == null) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null || mc.gui == null || !(mc.gui.screen() instanceof DialogScreen<?> screen)) {
            return false;
        }
        LinguaConfig cfg = TextTranslator.configRef();
        if (cfg == null || !cfg.enabled || cfg.compatSafeMode
                || !com.orqol.lang.Lang.translationOn()
                || TextTranslator.autoTranslationSuppressed()) {
            return false;
        }
        try {
            Font font = mc.font;
            boolean dj = DjBoothText.active(screen);
            if (containsDialogPuaFont(seq)) {
                return renderDialogPuaLine(collector, font, align, x, y, params, seq, cfg.useDefaultFontForChinese, dj);
            }
            return renderPlainDialogLine(collector, font, align, x, y, params, seq, cfg.useDefaultFontForChinese, dj);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean renderDialogPuaLine(
            ActiveTextCollector collector,
            Font font,
            TextAlignment align,
            int x,
            int y,
            ActiveTextCollector.Parameters params,
            FormattedCharSequence seq,
            boolean useDefaultFont,
            boolean dj
    ) {
        ParsedComposer parsed = getOrParse(font, seq);
        if (parsed == null || parsed.spans.isEmpty()) {
            return false;
        }
        int left = align.calculateLeft(x, font, seq);
        BitSet maskedSlots = null;
        List<OverlayDraw> draws = null;
        for (ComposerSpan span : parsed.spans) {
            int drawY = y + (VANILLA_ASCENT - span.strip.ascent);
            float spanCenterX = left + (span.minX + span.maxX) * 0.5f;
            String zh;
            boolean djLabel = dj && span.strip.font == DialogFont.COMPOSER;
            if (djLabel) {
                zh = DjBoothText.label(span.text);
                if (zh == null && isTranslatableLabel(span.text)) {
                    zh = lookupDialogTerm(span.text.toLowerCase(Locale.ROOT));
                }
            } else if (span.strip.font == DialogFont.COMPOSER) {
                if (!isTranslatableLabel(span.text)) continue;
                updateSectionFrame(drawY);
                recordSectionHeader(span.text, spanCenterX, drawY);
                zh = translateComposerLabel(span.text, sectionContext(spanCenterX, drawY));
            } else {
                zh = translateDialogLabel(span.text);
            }
            if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(span.text)) {
                continue;
            }
            Style drawStyle = useDefaultFont ? span.style.withFont(DEFAULT_FONT) : span.style;
            if (!span.strip.hasShadow) {
                // RenderingTextCollector 始终传 dropShadow=true；用透明阴影色还原 text.png 的扁平无阴影效果
                drawStyle = drawStyle.withShadowColor(0);
            }
            Component zhComp = Component.literal(zh).setStyle(drawStyle);
            int zhWidth = font.width(zhComp);
            float visualWidth = span.visualWidth();
            float maxAllowed = Math.max(visualWidth + 20.0f, visualWidth * 1.5f);
            if (zhWidth > maxAllowed) {
                continue;
            }
            if (maskedSlots == null) {
                maskedSlots = new BitSet();
                draws = new ArrayList<>(parsed.spans.size());
            }
            for (int slot : span.slots) {
                maskedSlots.set(slot);
            }
            // DJ tracks share a left edge just beside the coloured stripe, even the two-letter FX row.
            boolean centerAlign = !(djLabel && DjBoothText.isTrack(span.text))
                    && shouldCenterSpan(span, parsed.petsCenteredRow);
            int drawX = centerAlign
                    ? Math.round(left + span.minX + (visualWidth - zhWidth) * 0.5f)
                    : Math.round(left + span.minX);
            draws.add(new OverlayDraw(zhComp.getVisualOrderText(), drawX, drawY));
        }
        if (draws == null || draws.isEmpty()) {
            return false;
        }

        final BitSet maskBits = maskedSlots;
        FormattedCharSequence maskedSeq = sink -> {
            int[] slot = {0};
            return seq.accept((index, style, cp) -> {
                int cur = slot[0]++;
                Style out = maskBits.get(cur) ? com.orqol.lang.TextMask.mask(style) : style;
                return sink.accept(index, out, cp);
            });
        };

        RENDERING_DEPTH.set(RENDERING_DEPTH.get() + 1);
        try {
            collector.accept(TextAlignment.LEFT, left, y, params, maskedSeq);
            for (OverlayDraw draw : draws) {
                collector.accept(TextAlignment.LEFT, draw.x, draw.y, params, draw.seq);
            }
        } finally {
            int cur = RENDERING_DEPTH.get();
            RENDERING_DEPTH.set(cur > 0 ? cur - 1 : 0);
        }
        return true;
    }

    private static boolean renderPlainDialogLine(
            ActiveTextCollector collector,
            Font font,
            TextAlignment align,
            int x,
            int y,
            ActiveTextCollector.Parameters params,
            FormattedCharSequence seq,
            boolean useDefaultFont,
            boolean dj
    ) {
        StringBuilder sb = new StringBuilder();
        Style[] firstStyle = {null};
        boolean[] unsafe = {false};
        seq.accept((index, style, cp) -> {
            Style st = style == null ? Style.EMPTY : style;
            if (!isDefaultOrUnspecifiedFont(st) || isPrivateGlyph(cp)) {
                unsafe[0] = true;
                return false;
            }
            if (firstStyle[0] == null && !Character.isWhitespace(cp)) {
                firstStyle[0] = st;
            }
            sb.appendCodePoint(cp);
            return true;
        });
        if (unsafe[0] || sb.isEmpty()) {
            return false;
        }
        String raw = sb.toString();
        String trimmed = raw.trim();
        if (!isTranslatableLabel(trimmed) && !(dj && DjBoothText.shortLabel(trimmed))) {
            return false;
        }
        String zh = dj ? DjBoothText.label(trimmed) : translateDialogLabel(trimmed);
        if (dj && zh == null) zh = lookupDialogTerm(trimmed.toLowerCase(Locale.ROOT));
        if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(trimmed)) {
            return false;
        }
        Style base = firstStyle[0] == null ? Style.EMPTY : firstStyle[0];
        if (useDefaultFont) {
            base = base.withFont(DEFAULT_FONT);
        }
        FormattedCharSequence zhSeq = Component.literal(zh).setStyle(base).getVisualOrderText();

        RENDERING_DEPTH.set(RENDERING_DEPTH.get() + 1);
        try {
            collector.accept(align, x, y, params, zhSeq);
        } finally {
            int cur = RENDERING_DEPTH.get();
            RENDERING_DEPTH.set(cur > 0 ? cur - 1 : 0);
        }
        return true;
    }

    private static void updateSectionFrame(int drawY) {
        if (lastComposerDrawY != Integer.MIN_VALUE && drawY < lastComposerDrawY - 24) {
            lastNoteLengthCenterX = Float.NaN;
            lastNoteLengthY = Integer.MIN_VALUE;
            lastTempoCenterX = Float.NaN;
            lastTempoY = Integer.MIN_VALUE;
        }
        lastComposerDrawY = drawY;
    }

    static void recordSectionHeader(String text, float centerX, int drawY) {
        if (text == null) {
            return;
        }
        String lower = text.trim().toLowerCase(Locale.ROOT);
        if ("note length".equals(lower)) {
            lastNoteLengthCenterX = centerX;
            lastNoteLengthY = drawY;
        } else if ("tempo".equals(lower)) {
            lastTempoCenterX = centerX;
            lastTempoY = drawY;
        }
    }

    static String sectionContext(float centerX, int drawY) {
        int dyNote = Integer.MAX_VALUE;
        if (!Float.isNaN(lastNoteLengthCenterX) && Math.abs(centerX - lastNoteLengthCenterX) <= SECTION_MAX_DX) {
            int dy = drawY - lastNoteLengthY;
            if (dy >= SECTION_MIN_DY && dy <= SECTION_MAX_DY) {
                dyNote = dy;
            }
        }
        int dyTempo = Integer.MAX_VALUE;
        if (!Float.isNaN(lastTempoCenterX) && Math.abs(centerX - lastTempoCenterX) <= SECTION_MAX_DX) {
            int dy = drawY - lastTempoY;
            if (dy >= SECTION_MIN_DY && dy <= SECTION_MAX_DY) {
                dyTempo = dy;
            }
        }
        if (dyNote == Integer.MAX_VALUE && dyTempo == Integer.MAX_VALUE) {
            return null;
        }
        return dyTempo < dyNote ? "tempo" : "note length";
    }

    /**
     * 作曲台 PUA 文本条专用严格白名单译法：仅翻译已确认的乐器标题与控件按钮，
     * 不走本地通用缓存或机器翻译，从而彻底保护鼓组行标签（Splash / Crash / Hi-Hat / F. Tom / R. Tom / Snare / Kick）、
     * 音高/人声/DJ 采样标签与玩家自拟曲目名。
     */
    static String translateComposerLabel(String text) {
        return translateComposerLabel(text, null);
    }

    static String translateComposerLabel(String text, String section) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if ("medium".equals(lower)) {
            if ("tempo".equals(section)) {
                return "中速";
            }
            // 新版作曲台节奏改用 BPM 数值并隐藏了 Note Length 标题，单独出现的 Medium 即音符长度“中”
            return "中";
        }
        Matcher vol = COMPOSER_VOL_PATTERN.matcher(trimmed);
        if (vol.matches()) {
            return "音量 " + vol.group(1);
        }
        Matcher fade = COMPOSER_FADE_PATTERN.matcher(trimmed);
        if (fade.matches()) {
            String unit = fade.group(2);
            String zhUnit = unit == null ? "" : ("s".equalsIgnoreCase(unit) ? "秒" : ("b".equalsIgnoreCase(unit) ? "拍" : unit));
            return "淡出 " + fade.group(1) + zhUnit;
        }
        // OR+ 的定稿词典优先于 LF 新硬编码词表，避免把既有的“三角钢琴/签名”改成另一套译名。
        if (!COMPOSER_PROTECTED_LABELS.contains(lower)) {
            String orqol = orqolExact(trimmed);
            if (orqol != null) {
                return orqol;
            }
        }
        return lookupDialogTerm(lower);
    }

    /** 查白名单词条，并兼容按钮动态后缀标点（如 Confirm? → 确认？、Playing... → 播放中…）。 */
    private static String lookupDialogTerm(String lower) {
        String exact = DIALOG_TERMS.get(lower);
        if (exact != null) {
            return exact;
        }
        int len = lower.length();
        if (len > 3 && lower.endsWith("...")) {
            String base = DIALOG_TERMS.get(lower.substring(0, len - 3).trim());
            return base == null ? null : base + "…";
        }
        if (len > 1) {
            char last = lower.charAt(len - 1);
            if (last == '?' || last == '!') {
                String base = DIALOG_TERMS.get(lower.substring(0, len - 1).trim());
                if (base != null) {
                    return base + (last == '?' ? "？" : "！");
                }
            }
        }
        return null;
    }

    private static String orqolExact(String text) {
        try {
            String zh = com.orqol.lang.Lang.dictionaryExact(text);
            if (zh != null && !zh.isBlank() && !zh.equalsIgnoreCase(text)) {
                return zh;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static String translateDialogLabel(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (COMPOSER_PROTECTED_LABELS.contains(lower) || NameGuard.isOnlyName(trimmed)) {
            return null;
        }
        String orqol = orqolExact(trimmed);
        if (orqol != null) {
            return orqol;
        }
        String direct = lookupDialogTerm(lower);
        if (direct != null) {
            return direct;
        }
        String local = TextTranslator.lookupLocalOnly(trimmed);
        if (local != null && !local.isBlank() && !local.equalsIgnoreCase(trimmed)) {
            return local;
        }
        return TextTranslator.translateHudSegment(trimmed);
    }

    private static ParsedComposer getOrParse(Font font, FormattedCharSequence seq) {
        if (PARSE_CACHE.containsKey(seq)) {
            return PARSE_CACHE.get(seq);
        }
        Font.Provider provider = ((WynnDialogueTextRendererAccessor) font).lingua$getGlyphsProvider();
        ParsedComposer parsed = provider == null ? null : parseComposer(seq, new LiveAdvance(provider));
        if (parsed != null && parsed.spans.isEmpty()) {
            parsed = null;
        }
        if (PARSE_CACHE.size() >= MAX_PARSE_CACHE) {
            PARSE_CACHE.clear();
        }
        PARSE_CACHE.put(seq, parsed);
        return parsed;
    }

    static DialogFont dialogFontOf(FontDescription font) {
        if (!(font instanceof FontDescription.Resource res)) {
            return null;
        }
        Identifier id = res.id();
        if (id == null || !"minecraft".equals(id.getNamespace())) {
            return null;
        }
        String path = id.getPath();
        if (COMPOSER_FONT_PATH.equals(path)) {
            return DialogFont.COMPOSER;
        }
        if (PETS_FONT_PATH.equals(path)) {
            return DialogFont.PETS;
        }
        if (KIT_FONT_PATH.equals(path)) {
            return DialogFont.KIT;
        }
        return null;
    }

    static boolean isComposerFont(FontDescription font) {
        return dialogFontOf(font) == DialogFont.COMPOSER;
    }

    private static boolean containsDialogPuaFont(FormattedCharSequence seq) {
        boolean[] found = {false};
        seq.accept((index, style, cp) -> {
            if (dialogFontOf(style == null ? null : style.getFont()) != null) {
                found[0] = true;
                return false;
            }
            return true;
        });
        return found[0];
    }

    private static boolean isDialogSpace(DialogFont kind, int cp) {
        if (cp == ' ' || cp == 0x200C || cp == 0x200B || (cp >= 0xF800 && cp <= 0xF83F)) {
            return true;
        }
        if (kind == DialogFont.KIT) {
            return cp == 0xE020 || cp == 0xE100;
        }
        return cp == 0xE020
                || (cp >= 0xE030 && cp <= 0xE038)
                || (cp >= 0xE040 && cp <= 0xE048);
    }

    static TextStrip stripOf(int cp) {
        return stripOf(DialogFont.COMPOSER, cp);
    }

    static TextStrip stripOf(DialogFont kind, int cp) {
        if (kind == null) {
            return null;
        }
        if (kind == DialogFont.COMPOSER) {
            for (TextStrip strip : COMPOSER_STRIPS) {
                if (cp >= strip.base && cp < strip.base + STRIP_LEN) {
                    return strip;
                }
            }
            return null;
        }
        if (kind == DialogFont.PETS) {
            if (cp >= 0xE200 && cp < 0xE200 + PETS_STRIP_COUNT * PETS_STRIP_STRIDE) {
                int idx = (cp - 0xE200) / PETS_STRIP_STRIDE;
                int off = (cp - 0xE200) % PETS_STRIP_STRIDE;
                return off < STRIP_LEN ? PETS_PLAIN_STRIPS[idx] : null;
            }
            if (cp >= 0xE600 && cp < 0xE600 + PETS_STRIP_COUNT * PETS_STRIP_STRIDE) {
                int idx = (cp - 0xE600) / PETS_STRIP_STRIDE;
                int off = (cp - 0xE600) % PETS_STRIP_STRIDE;
                return off < STRIP_LEN ? PETS_SHADOW_STRIPS[idx] : null;
            }
            return null;
        }
        if (kind == DialogFont.KIT) {
            return cp >= KIT_LABEL_STRIP.base && cp < KIT_LABEL_STRIP.base + STRIP_LEN ? KIT_LABEL_STRIP : null;
        }
        return null;
    }

    static char decodeChar(TextStrip strip, int cp) {
        return (char) (0x21 + (cp - strip.base));
    }

    /**
     * 判断 PUA 文本条应居中还是左对齐：
     * - 作曲台与带阴影文字（标题/启用按钮）始终居中；
     * - {@code dialogs/pets} 中无阴影的表单标签（如 Price / You have / 状态栏）在非按钮/标题行时左对齐，
     *   与下方深色信息框或左侧状态图标精准齐边；禁用按钮行仍保持居中。
     */
    static boolean shouldCenterSpan(ComposerSpan span, boolean petsCenteredRow) {
        if (span.strip.font != DialogFont.PETS) {
            return true;
        }
        return span.strip.hasShadow || petsCenteredRow;
    }

    /** {@code dialogs/pets} 中属于顶栏标题、按钮或宠物卡片的行条 PUA 码点（行内文字居中）。 */
    private static boolean isPetsCenteredRowGlyph(int cp) {
        return (cp >= 0xEA00 && cp <= 0xEA01)      // page topbar
                || (cp >= 0xEA0A && cp <= 0xEA10)  // page buttons (green/grey/red)
                || (cp >= 0xEA20 && cp <= 0xEA21)  // page_dead topbar
                || (cp >= 0xEA2C && cp <= 0xEA30)  // page_dead disabled grey + red buttons
                || (cp >= 0xEB00 && cp <= 0xEB01)  // list topbar
                || (cp >= 0xEB0E && cp <= 0xEB10)  // list pagination bar
                || (cp >= 0xEB80 && cp <= 0xEB81)  // shop topbar
                || (cp >= 0xEB8C && cp <= 0xEB8E)  // shop Cancel / Adopt buttons
                || (cp >= 0xEBA0 && cp <= 0xEBA1)  // shop_poor topbar
                || (cp >= 0xEBAC && cp <= 0xEBAE)  // shop_poor Cancel / disabled Adopt buttons
                || (cp >= 0xEC00 && cp <= 0xEC3F)  // pet list cards
                || (cp >= 0xED00 && cp <= 0xED01)  // peanut shop topbar
                || (cp >= 0xED0C && cp <= 0xED0D)  // peanut shop bottom buttons
                || (cp >= 0xED80 && cp <= 0xED81)  // peanut_heal topbar
                || (cp >= 0xED87 && cp <= 0xED88)  // peanut_heal button
                || (cp >= 0xEDA0 && cp <= 0xEDA1)  // peanut_heal_done topbar
                || (cp >= 0xEDA7 && cp <= 0xEDA8); // peanut_heal_done disabled button
    }

    static ParsedComposer parseComposer(FormattedCharSequence seq, AdvanceLookup advances) {
        List<ComposerSpan> spans = new ArrayList<>();
        float[] cursorX = {0.0f};
        int[] slotIdx = {0};
        SpanBuilder[] holder = {null};
        boolean[] petsCenteredRow = {false};

        seq.accept((index, style, cp) -> {
            int slot = slotIdx[0]++;
            Style st = style == null ? Style.EMPTY : style;
            FontDescription font = st.getFont();
            boolean bold = st.isBold();
            float adv = advances.advance(font, cp, bold);
            float gx = cursorX[0];
            cursorX[0] = gx + adv;

            DialogFont kind = dialogFontOf(font);
            if (kind == null) {
                if (holder[0] != null) {
                    finishSpan(holder[0], spans);
                    holder[0] = null;
                }
                return true;
            }
            if (kind == DialogFont.PETS && isPetsCenteredRowGlyph(cp)) {
                petsCenteredRow[0] = true;
            }

            if (isDialogSpace(kind, cp) || (adv <= 0.0f && adv >= -2.0f && cp > 0x7E)) {
                return true;
            }

            TextStrip strip = stripOf(kind, cp);
            if (strip == null || adv <= 0.0f || adv > MAX_GLYPH_ADVANCE) {
                if (holder[0] != null) {
                    finishSpan(holder[0], spans);
                    holder[0] = null;
                }
                return true;
            }

            char decoded = decodeChar(strip, cp);
            SpanBuilder b = holder[0];
            if (b != null) {
                float gap = gx - b.lastEndX;
                if (b.strip != strip || gap < MIN_KERNING_GAP_PX || gap > MAX_WORD_GAP_PX) {
                    finishSpan(b, spans);
                    b = null;
                } else if (gap >= SPACE_INSERT_GAP_PX) {
                    b.text.append(' ');
                }
            }
            if (b == null) {
                b = new SpanBuilder(strip, st, gx);
                holder[0] = b;
            }
            b.text.append(decoded);
            b.slots.add(slot);
            if (gx < b.minX) {
                b.minX = gx;
            }
            float endX = gx + adv;
            if (endX > b.maxX) {
                b.maxX = endX;
            }
            b.lastEndX = endX;
            return true;
        });

        if (holder[0] != null) {
            finishSpan(holder[0], spans);
        }
        return new ParsedComposer(seq, spans, petsCenteredRow[0]);
    }

    private static void finishSpan(SpanBuilder b, List<ComposerSpan> out) {
        String text = b.text.toString().trim();
        if (!isTranslatableLabel(text) && !(b.strip.font == DialogFont.COMPOSER && DjBoothText.shortLabel(text))) {
            return;
        }
        int[] slotArr = new int[b.slots.size()];
        for (int i = 0; i < b.slots.size(); i++) {
            slotArr[i] = b.slots.get(i);
        }
        out.add(new ComposerSpan(text, b.strip, b.style, b.minX, b.maxX, slotArr));
    }

    /** 过滤音高（C#5 / A4）、页码（1-32）、纯数字与命令网址；要求至少 3 个连续英文字母。 */
    static boolean isTranslatableLabel(String text) {
        if (text == null) {
            return false;
        }
        // 作曲台作者署名是一个只有两个字母的独立标签；其它检索仍要求 3 个连续字母，
        // 以免把音名 C5、页码和纯数字当成文本。
        if (text.equalsIgnoreCase("by")) {
            return true;
        }
        if (text.length() < 3 || Normalizer.isMostlyCjk(text)) {
            return false;
        }
        if (TextTranslator.looksLikeCommandOrUrl(text)) {
            return false;
        }
        int run = 0;
        int longest = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                run++;
                if (run > longest) {
                    longest = run;
                }
            } else {
                run = 0;
            }
        }
        return longest >= 3;
    }

    private static boolean isDefaultOrUnspecifiedFont(Style style) {
        FontDescription font = style.getFont();
        if (font == null || font.equals(FontDescription.DEFAULT)) {
            return true;
        }
        if (font instanceof FontDescription.Resource res) {
            Identifier id = res.id();
            return id == null || ("minecraft".equals(id.getNamespace()) && "default".equals(id.getPath()));
        }
        return false;
    }

    private static boolean isPrivateGlyph(int cp) {
        return (cp >= 0xE000 && cp <= 0xF8FF) || cp >= 0xF0000;
    }

    enum DialogFont {
        COMPOSER,
        PETS,
        KIT
    }

    private static final TextStrip[] COMPOSER_STRIPS = {
            new TextStrip(DialogFont.COMPOSER, 0xE1A0, 14, true),
            new TextStrip(DialogFont.COMPOSER, 0xE200, 7, false),
            new TextStrip(DialogFont.COMPOSER, 0xE280, 9, true),
            new TextStrip(DialogFont.COMPOSER, 0xE300, 11, true),
            new TextStrip(DialogFont.COMPOSER, 0xE380, 10, true)
    };

    private static TextStrip[] buildPetsStrips(int firstBase, int firstAscent, boolean hasShadow) {
        TextStrip[] arr = new TextStrip[PETS_STRIP_COUNT];
        for (int i = 0; i < PETS_STRIP_COUNT; i++) {
            arr[i] = new TextStrip(DialogFont.PETS, firstBase + i * PETS_STRIP_STRIDE, firstAscent + i, hasShadow);
        }
        return arr;
    }

    static final class TextStrip {
        final DialogFont font;
        final int base;
        final int ascent;
        final boolean hasShadow;

        TextStrip(DialogFont font, int base, int ascent, boolean hasShadow) {
            this.font = font;
            this.base = base;
            this.ascent = ascent;
            this.hasShadow = hasShadow;
        }
    }

    interface AdvanceLookup {
        float advance(FontDescription font, int codePoint, boolean bold);
    }

    private static final class LiveAdvance implements AdvanceLookup {
        private final Font.Provider provider;
        private final Map<FontDescription, GlyphSource> sources = new HashMap<>();

        private LiveAdvance(Font.Provider provider) {
            this.provider = provider;
        }

        @Override
        public float advance(FontDescription font, int codePoint, boolean bold) {
            FontDescription key = font == null ? DEFAULT_FONT : font;
            GlyphSource src = sources.computeIfAbsent(key, provider::glyphs);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            return glyph == null ? 0.0f : glyph.info().getAdvance(bold);
        }
    }

    private static final class SpanBuilder {
        final TextStrip strip;
        final Style style;
        final StringBuilder text = new StringBuilder();
        final List<Integer> slots = new ArrayList<>();
        float minX;
        float maxX;
        float lastEndX;

        SpanBuilder(TextStrip strip, Style style, float startX) {
            this.strip = strip;
            this.style = style;
            this.minX = startX;
            this.maxX = startX;
            this.lastEndX = startX;
        }
    }

    record ComposerSpan(String text, TextStrip strip, Style style, float minX, float maxX, int[] slots) {
        float visualWidth() {
            float raw = Math.max(0.0f, maxX - minX);
            return strip.hasShadow ? Math.max(0.0f, raw - 1.0f) : raw;
        }
    }

    record ParsedComposer(FormattedCharSequence seq, List<ComposerSpan> spans, boolean petsCenteredRow) {
    }

    private record OverlayDraw(FormattedCharSequence seq, int x, int y) {
    }
}
