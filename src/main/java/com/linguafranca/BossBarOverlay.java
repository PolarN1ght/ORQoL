package com.linguafranca;

import com.linguafranca.mixin.WynnDialogueTextRendererAccessor;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * 翻译 Origin Realms 顶部自定义 BossBar（{@code minecraft:boss_bar_1/2/3}）里的地名、
 * 玩家领域名、按键提示与活动标题（例如 {@code Marketplace} → {@code 市场}、
 * {@code Origin Isles} → {@code 起源群岛}、{@code mayor_mayo's Realm} → {@code mayor_mayo 的领域}）。
 *
 * <p>优先使用<b>动态贴合胶囊重绘</b>：识别 Origin Realms 的胶囊底图切字（{@code U+A201..U+A209}，
 * {@code 0x80000000}、高 14px、两端 1px 圆角切边），按译文实际宽度收缩或扩展每个胶囊，
 * 保留原始内边距、图标、徽章、胶囊间距并整行重新居中；这样 2 字短词（如「市场」）不会显得框大字小，
 * 偏长译文也不会被防溢出策略跳过。
 * 若遇到不含胶囊底图或含胶囊外未知元素的 BossBar，则自动回退到零偏移透明遮罩模式，确保绝不错位。
 */
public final class BossBarOverlay {
    private static final FontDescription DEFAULT_FONT =
            new FontDescription.Resource(Identifier.withDefaultNamespace("default"));
    private static final String RAISED_PREFIX = "raised_fonts/";
    private static final String RAISED_MC_INFIX = "/minecraft/";

    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;
    private static final int OR_NEG_ONE = 0xC1FA;
    private static final int PILL_END_CP = 0xA201;
    private static final int PILL_CENTER_MIN_CP = 0xA202;
    private static final int PILL_CENTER_MAX_CP = 0xA209;
    private static final int PILL_HEIGHT = 14;
    private static final int PILL_BG_BASE_ALPHA = 128;
    private static final int TEXT_TO_BG_ASCENT_DELTA = 3;
    private static final int VANILLA_ASCENT = 7;

    private static final float MAX_WORD_GAP_PX = 6.5f;
    private static final float SPACE_INSERT_GAP_PX = 2.0f;
    private static final float MAX_ASCII_ADVANCE = 10.0f;
    private static final float WIDTH_OVERFLOW_TOL_PX = 3.0f;
    private static final float PILL_MERGE_TOL_PX = 2.0f;
    private static final float PILL_HIT_PAD_PX = 2.5f;
    private static final float MIN_PILL_WIDTH_PX = 12.0f;
    private static final int MAX_PARSE_CACHE = 16;

    private static final Pattern CLOCK_LIKE =
            Pattern.compile("^\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s*[AP]M)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern POSSESSIVE_PLACE = Pattern.compile(
            "^([A-Za-z0-9_]{3,16})(?:['\\u2019]s)\\s+(Realm|Island|Home|Plot|Shop|World)$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern POSSESSIVE_S_PLACE = Pattern.compile(
            "^([A-Za-z0-9_]{2,15}s)['\\u2019]\\s+(Realm|Island|Home|Plot|Shop|World)$",
            Pattern.CASE_INSENSITIVE
    );

    private static final ThreadLocal<Integer> BOSSBAR_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Integer> RENDERING_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final Map<Component, ParsedBossBar> PARSE_CACHE = new IdentityHashMap<>();

    private BossBarOverlay() {
    }

    public static void enterBossBar() {
        BOSSBAR_DEPTH.set(BOSSBAR_DEPTH.get() + 1);
    }

    public static void exitBossBar() {
        int cur = BOSSBAR_DEPTH.get();
        BOSSBAR_DEPTH.set(cur > 0 ? cur - 1 : 0);
    }

    public static void resetBossBarDepth() {
        BOSSBAR_DEPTH.set(0);
    }

    public static boolean tryRenderBossBar(
            GuiGraphicsExtractor gfx,
            Font font,
            Component text,
            int x,
            int y,
            int color,
            boolean dropShadow
    ) {
        if (BOSSBAR_DEPTH.get() <= 0 || RENDERING_DEPTH.get() > 0) {
            return false;
        }
        if (gfx == null || font == null || text == null || !TextTranslator.bossBarOverlayEnabled()) {
            return false;
        }
        try {
            ParsedBossBar parsed = getOrParse(font, text);
            if (parsed == null || parsed.spans.isEmpty()) {
                return false;
            }
            if (parsed.dynamicPillsReady) {
                DynamicLayout layout = buildDynamicLayout(parsed, x, y, BossBarOverlay::translateLabel,
                        (zh, st) -> font.width(Component.literal(zh).setStyle(st)));
                if (layout != null) {
                    renderDynamicLayout(gfx, font, layout, color, dropShadow);
                    return true;
                }
            }
            return renderFallbackZeroOffset(gfx, font, parsed, x, y, color, dropShadow);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean renderFallbackZeroOffset(
            GuiGraphicsExtractor gfx,
            Font font,
            ParsedBossBar parsed,
            int x,
            int y,
            int color,
            boolean dropShadow
    ) {
        BitSet maskedSlots = null;
        List<OverlayDraw> draws = null;
        for (TextSpan span : parsed.spans) {
            String zh = translateLabel(span.text);
            if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(span.text)) {
                continue;
            }
            Style drawStyle = span.style.withFont(DEFAULT_FONT);
            Component zhComp = Component.literal(zh).setStyle(drawStyle);
            int zhWidth = font.width(zhComp);
            float spanWidth = span.width();
            if (zhWidth > spanWidth + WIDTH_OVERFLOW_TOL_PX) {
                continue;
            }
            if (maskedSlots == null) {
                maskedSlots = new BitSet();
                draws = new ArrayList<>(parsed.spans.size());
            }
            for (int slot : span.slots) {
                maskedSlots.set(slot);
            }
            int drawX = Math.round(x + span.minX + (spanWidth - zhWidth) * 0.5f);
            int drawY = y + (VANILLA_ASCENT - span.ascent);
            draws.add(new OverlayDraw(zhComp, drawX, drawY));
        }
        if (draws == null || draws.isEmpty()) {
            return false;
        }

        final FormattedCharSequence origSeq = parsed.seq;
        final BitSet maskBits = maskedSlots;
        FormattedCharSequence maskedSeq = sink -> {
            int[] slot = {0};
            return origSeq.accept((index, style, cp) -> {
                int cur = slot[0]++;
                Style out = maskBits.get(cur) ? com.orqol.lang.TextMask.mask(style) : style;
                return sink.accept(index, out, cp);
            });
        };

        RENDERING_DEPTH.set(RENDERING_DEPTH.get() + 1);
        try {
            gfx.text(font, maskedSeq, x, y, color, dropShadow);
            for (OverlayDraw draw : draws) {
                gfx.text(font, draw.component, draw.x, draw.y, color, dropShadow);
            }
        } finally {
            int cur = RENDERING_DEPTH.get();
            RENDERING_DEPTH.set(cur > 0 ? cur - 1 : 0);
        }
        return true;
    }

    private static void renderDynamicLayout(
            GuiGraphicsExtractor gfx,
            Font font,
            DynamicLayout layout,
            int color,
            boolean dropShadow
    ) {
        int rawAlpha = (color >>> 24) & 0xFF;
        if (rawAlpha == 0) {
            rawAlpha = 255;
        }
        int pillAlpha = Math.round(PILL_BG_BASE_ALPHA * (rawAlpha / 255.0f));
        int pillColor = pillAlpha << 24;

        RENDERING_DEPTH.set(RENDERING_DEPTH.get() + 1);
        try {
            for (PillDraw pill : layout.pills) {
                int px = pill.x;
                int py = pill.topY;
                int w = pill.width;
                if (w < 2) {
                    gfx.fill(px, py, px + Math.max(1, w), py + PILL_HEIGHT, pillColor);
                } else {
                    int innerW = w - 2;
                    // 左端 1px 圆角切边
                    gfx.fill(px, py + 1, px + 1, py + PILL_HEIGHT - 1, pillColor);
                    // 中央平底主体
                    gfx.fill(px + 1, py, px + 1 + innerW, py + PILL_HEIGHT, pillColor);
                    // 右端 1px 圆角切边
                    gfx.fill(px + 1 + innerW, py + 1, px + 2 + innerW, py + PILL_HEIGHT - 1, pillColor);
                }
            }
            for (GlyphDraw g : layout.glyphs) {
                FormattedCharSequence single = sink -> sink.accept(0, g.style, g.cp);
                gfx.text(font, single, g.x, g.y, color, dropShadow);
            }
            for (OverlayDraw draw : layout.labels) {
                gfx.text(font, draw.component, draw.x, draw.y, color, dropShadow);
            }
        } finally {
            int cur = RENDERING_DEPTH.get();
            RENDERING_DEPTH.set(cur > 0 ? cur - 1 : 0);
        }
    }

    static DynamicLayout buildDynamicLayout(
            ParsedBossBar parsed,
            int originX,
            int originY,
            java.util.function.Function<String, String> translator,
            java.util.function.BiFunction<String, Style, Integer> widthFn
    ) {
        if (parsed == null || !parsed.dynamicPillsReady || parsed.pills.isEmpty()) {
            return null;
        }
        // 1. 预翻译每个 span，若没有任何译文命中则交回原版绘制
        Map<TextSpan, String> zhBySpan = new IdentityHashMap<>();
        Map<TextSpan, Integer> zhWidthBySpan = new IdentityHashMap<>();
        boolean anyChanged = false;
        for (TextSpan span : parsed.spans) {
            String zh = translator.apply(span.text);
            if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(span.text)) {
                continue;
            }
            Style drawStyle = span.style.withFont(DEFAULT_FONT);
            int zw = widthFn.apply(zh, drawStyle);
            zhBySpan.put(span, zh);
            zhWidthBySpan.put(span, zw);
            anyChanged = true;
        }
        if (!anyChanged) {
            return null;
        }

        // 2. 将每个被译出的 span 槽位标出（其余槽位的前景字形保持原样并随胶囊重排）
        BitSet translatedSlots = new BitSet();
        for (TextSpan span : zhBySpan.keySet()) {
            for (int slot : span.slots) {
                translatedSlots.set(slot);
            }
        }

        // 3. 按 bgAscent 分行处理，每行独立按自身原始总宽重新居中
        Map<Integer, List<Pill>> rows = new HashMap<>();
        for (Pill pill : parsed.pills) {
            rows.computeIfAbsent(pill.bgAscent, k -> new ArrayList<>()).add(pill);
        }

        List<PillDraw> pillDraws = new ArrayList<>(parsed.pills.size());
        List<GlyphDraw> glyphDraws = new ArrayList<>(parsed.fgGlyphs.size());
        List<OverlayDraw> labelDraws = new ArrayList<>(zhBySpan.size());

        for (Map.Entry<Integer, List<Pill>> rowEntry : rows.entrySet()) {
            int bgAscent = rowEntry.getKey();
            List<Pill> rowPills = rowEntry.getValue();
            rowPills.sort(Comparator.comparingDouble(p -> p.minX));

            float origRowLeft = rowPills.get(0).minX;
            float origRowRight = rowPills.get(rowPills.size() - 1).maxX;
            float origRowWidth = origRowRight - origRowLeft;

            float[] newWidths = new float[rowPills.size()];
            List<List<Item>> pillItems = new ArrayList<>(rowPills.size());
            float newRowWidth = 0.0f;

            for (int pi = 0; pi < rowPills.size(); pi++) {
                Pill pill = rowPills.get(pi);
                List<Item> items = new ArrayList<>();
                for (TextSpan span : parsed.spans) {
                    if (span.pillIndex == pill.index && zhBySpan.containsKey(span)) {
                        items.add(new Item(span.minX, span.maxX, span, null));
                    }
                }
                for (FgGlyph g : parsed.fgGlyphs) {
                    if (g.pillIndex == pill.index && !translatedSlots.get(g.slot)) {
                        items.add(new Item(g.minX, g.maxX, null, g));
                    }
                }
                items.sort(Comparator.comparingDouble(it -> it.minX));
                pillItems.add(items);

                float delta = 0.0f;
                for (Item it : items) {
                    if (it.span != null) {
                        delta += zhWidthBySpan.get(it.span) - it.span.width();
                    }
                }
                float nw = Math.max(MIN_PILL_WIDTH_PX, pill.width() + delta);
                newWidths[pi] = nw;
                newRowWidth += nw;
                if (pi > 0) {
                    float gap = Math.max(0.0f, pill.minX - rowPills.get(pi - 1).maxX);
                    newRowWidth += gap;
                }
            }

            float cursorPillX = originX + origRowLeft + (origRowWidth - newRowWidth) * 0.5f;
            int topY = originY + (VANILLA_ASCENT - bgAscent);

            for (int pi = 0; pi < rowPills.size(); pi++) {
                Pill pill = rowPills.get(pi);
                float nw = newWidths[pi];
                int pillX = Math.round(cursorPillX);
                pillDraws.add(new PillDraw(pillX, topY, Math.round(nw)));

                float shiftX = 0.0f;
                for (Item it : pillItems.get(pi)) {
                    if (it.span != null) {
                        String zh = zhBySpan.get(it.span);
                        int zw = zhWidthBySpan.get(it.span);
                        Style drawStyle = it.span.style.withFont(DEFAULT_FONT);
                        int drawX = Math.round(cursorPillX + (it.minX - pill.minX) + shiftX);
                        int drawY = originY + (VANILLA_ASCENT - it.span.ascent);
                        labelDraws.add(new OverlayDraw(Component.literal(zh).setStyle(drawStyle), drawX, drawY));
                        shiftX += zw - it.span.width();
                    } else {
                        FgGlyph g = it.glyph;
                        int drawX = Math.round(cursorPillX + (g.minX - pill.minX) + shiftX);
                        glyphDraws.add(new GlyphDraw(g.cp, g.style, drawX, originY));
                    }
                }

                cursorPillX += nw;
                if (pi + 1 < rowPills.size()) {
                    float gap = Math.max(0.0f, rowPills.get(pi + 1).minX - pill.maxX);
                    cursorPillX += gap;
                }
            }
        }

        return new DynamicLayout(pillDraws, glyphDraws, labelDraws);
    }

    private static ParsedBossBar getOrParse(Font font, Component text) {
        if (PARSE_CACHE.containsKey(text)) {
            return PARSE_CACHE.get(text);
        }
        FormattedCharSequence seq = text.getVisualOrderText();
        if (!containsBossBarFont(seq)) {
            cachePut(text, null);
            return null;
        }
        Font.Provider provider = ((WynnDialogueTextRendererAccessor) font).lingua$getGlyphsProvider();
        ParsedBossBar parsed = provider == null ? null : parse(seq, new LiveAdvance(provider));
        if (parsed != null && parsed.spans.isEmpty()) {
            parsed = null;
        }
        cachePut(text, parsed);
        return parsed;
    }

    private static void cachePut(Component key, ParsedBossBar value) {
        if (PARSE_CACHE.size() >= MAX_PARSE_CACHE) {
            PARSE_CACHE.clear();
        }
        PARSE_CACHE.put(key, value);
    }

    /** 判断组件是否含 Origin Realms 专用 boss_bar_1/2/3 字体（若是，交由 BossBarOverlay 接管）。 */
    public static boolean containsBossBarFont(Component component) {
        if (component == null) {
            return false;
        }
        boolean[] found = {false};
        component.visit((style, part) -> {
            if (part != null && !part.isEmpty()
                    && bossBarAscent(style == null ? null : style.getFont()) != Integer.MIN_VALUE) {
                found[0] = true;
                return java.util.Optional.of(Boolean.TRUE);
            }
            return java.util.Optional.empty();
        }, Style.EMPTY);
        return found[0];
    }

    private static boolean containsBossBarFont(FormattedCharSequence seq) {
        boolean[] found = {false};
        seq.accept((index, style, cp) -> {
            if (bossBarAscent(style == null ? null : style.getFont()) != Integer.MIN_VALUE) {
                found[0] = true;
                return false;
            }
            return true;
        });
        return found[0];
    }

    static int bossBarAscent(FontDescription font) {
        if (!(font instanceof FontDescription.Resource res)) {
            return Integer.MIN_VALUE;
        }
        Identifier id = res.id();
        if (id == null) {
            return Integer.MIN_VALUE;
        }
        String ns = id.getNamespace();
        String path = id.getPath();
        int raiseOffset = 0;
        if ("generated".equals(ns) && path.startsWith(RAISED_PREFIX)) {
            int infix = path.indexOf(RAISED_MC_INFIX, RAISED_PREFIX.length());
            if (infix < 0) {
                return Integer.MIN_VALUE;
            }
            try {
                raiseOffset = Integer.parseInt(path.substring(RAISED_PREFIX.length(), infix));
            } catch (NumberFormatException ignored) {
                return Integer.MIN_VALUE;
            }
            path = path.substring(infix + RAISED_MC_INFIX.length());
        } else if (!"minecraft".equals(ns)) {
            return Integer.MIN_VALUE;
        }
        int base = switch (path) {
            case "boss_bar_1" -> 3;
            case "boss_bar_2", "boss_bar_3" -> 5;
            default -> Integer.MIN_VALUE;
        };
        return base == Integer.MIN_VALUE ? Integer.MIN_VALUE : base + raiseOffset;
    }

    private static boolean isPillBgGlyph(int cp, int textAscent) {
        return textAscent != Integer.MIN_VALUE && cp >= PILL_END_CP && cp <= PILL_CENTER_MAX_CP;
    }

    static ParsedBossBar parse(FormattedCharSequence seq, AdvanceLookup advances) {
        List<TextSpan> spans = new ArrayList<>();
        List<Pill> pills = new ArrayList<>();
        List<FgGlyph> fgGlyphs = new ArrayList<>();
        float[] cursorX = {0.0f};
        int[] slotIdx = {0};
        SpanBuilder[] holder = {null};
        PillBuilder[] pillHolder = {null};

        seq.accept((index, style, cp) -> {
            int slot = slotIdx[0]++;
            Style st = style == null ? Style.EMPTY : style;
            FontDescription font = st.getFont();
            boolean bold = st.isBold();
            float adv = advances.advance(font, cp, bold);
            float gx = cursorX[0];
            cursorX[0] = gx + adv;

            if (cp == ZERO_WIDTH_NON_JOINER || cp == OR_NEG_ONE || (adv <= 0.0f && adv >= -2.0f && cp > 0x7E)) {
                return true;
            }
            if (cp == ' ') {
                return true;
            }

            int ascent = bossBarAscent(font);
            if (isPillBgGlyph(cp, ascent)) {
                if (holder[0] != null) {
                    finishSpan(holder[0], spans);
                    holder[0] = null;
                }
                int bgAscent = ascent + TEXT_TO_BG_ASCENT_DELTA;
                float sliceEnd = gx + Math.max(1.0f, adv - 1.0f);
                PillBuilder pb = pillHolder[0];
                if (pb != null && pb.bgAscent == bgAscent
                        && gx >= pb.minX - PILL_MERGE_TOL_PX && gx <= pb.maxX + PILL_MERGE_TOL_PX) {
                    pb.minX = Math.min(pb.minX, gx);
                    pb.maxX = Math.max(pb.maxX, sliceEnd);
                } else {
                    if (pb != null) {
                        pills.add(new Pill(pills.size(), pb.bgAscent, pb.minX, pb.maxX));
                    }
                    pillHolder[0] = new PillBuilder(bgAscent, gx, sliceEnd);
                }
                return true;
            }
            if (pillHolder[0] != null && adv > 0.0f) {
                pills.add(new Pill(pills.size(), pillHolder[0].bgAscent, pillHolder[0].minX, pillHolder[0].maxX));
                pillHolder[0] = null;
            }

            // 记录所有可见前景字形（含图标、徽章、时钟数字与文本），用于胶囊归属与动态重排
            if (adv > 0.0f) {
                fgGlyphs.add(new FgGlyph(slot, cp, st, ascent, gx, gx + adv));
            }

            boolean isAsciiText = ascent != Integer.MIN_VALUE
                    && cp >= 0x21 && cp <= 0x7E
                    && adv > 0.0f && adv <= MAX_ASCII_ADVANCE;

            if (!isAsciiText) {
                if (holder[0] != null) {
                    finishSpan(holder[0], spans);
                    holder[0] = null;
                }
                return true;
            }

            SpanBuilder b = holder[0];
            if (b != null) {
                float gap = gx - b.lastEndX;
                if (b.ascent != ascent || gap < -2.0f || gap > MAX_WORD_GAP_PX) {
                    finishSpan(b, spans);
                    b = null;
                } else if (gap >= SPACE_INSERT_GAP_PX) {
                    b.text.append(' ');
                }
            }
            if (b == null) {
                b = new SpanBuilder(ascent, st, gx);
                holder[0] = b;
            }
            b.text.append((char) cp);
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
        if (pillHolder[0] != null) {
            pills.add(new Pill(pills.size(), pillHolder[0].bgAscent, pillHolder[0].minX, pillHolder[0].maxX));
        }

        boolean dynamicReady = assignPills(pills, spans, fgGlyphs);
        return new ParsedBossBar(seq, spans, pills, fgGlyphs, dynamicReady);
    }

    private static boolean assignPills(List<Pill> pills, List<TextSpan> spans, List<FgGlyph> fgGlyphs) {
        if (pills.isEmpty() || spans.isEmpty() || fgGlyphs.isEmpty()) {
            return false;
        }
        // 所有可见前景字形都必须归属到某个已识别胶囊，否则安全回退到零偏移模式
        for (FgGlyph g : fgGlyphs) {
            int hit = findPillFor(pills, g.minX, g.maxX, g.textAscent);
            if (hit < 0) {
                return false;
            }
            g.pillIndex = hit;
        }
        for (TextSpan span : spans) {
            int hit = findPillFor(pills, span.minX, span.maxX, span.ascent);
            if (hit < 0) {
                return false;
            }
            span.pillIndex = hit;
        }
        return true;
    }

    private static int findPillFor(List<Pill> pills, float minX, float maxX, int textAscent) {
        float cx = (minX + maxX) * 0.5f;
        int best = -1;
        float bestDist = Float.MAX_VALUE;
        for (Pill p : pills) {
            if (textAscent != Integer.MIN_VALUE && Math.abs(p.bgAscent - (textAscent + TEXT_TO_BG_ASCENT_DELTA)) > 2) {
                continue;
            }
            if (cx >= p.minX - PILL_HIT_PAD_PX && cx <= p.maxX + PILL_HIT_PAD_PX) {
                float d = Math.abs(cx - (p.minX + p.maxX) * 0.5f);
                if (d < bestDist) {
                    bestDist = d;
                    best = p.index;
                }
            }
        }
        return best;
    }

    private static void finishSpan(SpanBuilder b, List<TextSpan> out) {
        String text = b.text.toString().trim();
        if (!isTranslatableLabel(text)) {
            return;
        }
        int[] slotArr = new int[b.slots.size()];
        for (int i = 0; i < b.slots.size(); i++) {
            slotArr[i] = b.slots.get(i);
        }
        out.add(new TextSpan(text, b.ascent, b.style, b.minX, b.maxX, slotArr));
    }

    static boolean isTranslatableLabel(String text) {
        if (text == null || text.length() < 3) {
            return false;
        }
        if (CLOCK_LIKE.matcher(text).matches()) {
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

    static String formatPossessivePlace(String text) {
        Matcher m = POSSESSIVE_PLACE.matcher(text);
        if (!m.matches()) {
            m = POSSESSIVE_S_PLACE.matcher(text);
            if (!m.matches()) {
                return null;
            }
        }
        String owner = m.group(1);
        String noun = switch (m.group(2).toLowerCase(Locale.ROOT)) {
            case "realm" -> "领域";
            case "island" -> "岛屿";
            case "home" -> "家园";
            case "plot" -> "地皮";
            case "shop" -> "商店";
            case "world" -> "世界";
            default -> null;
        };
        if (noun == null) {
            return null;
        }
        TextTranslator.learnPlayerName(owner);
        return owner + " 的" + noun;
    }

    private static String translateLabel(String text) {
        // 优先保护玩家领域/岛屿属格（如 LlamiLatte's Realm → LlamiLatte 的领域），防止旧缓存把玩家名翻成中文
        String possessive = formatPossessivePlace(text);
        if (possessive != null) {
            return possessive;
        }
        String label = com.orqol.lang.HudText.bossLabel(text);
        if (label != null) return label;
        String local = TextTranslator.lookupLocalOnly(text);
        if (local != null && !local.isBlank() && !local.equalsIgnoreCase(text)) {
            return local;
        }
        return TextTranslator.translateHudSegment(text);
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
        final int ascent;
        final Style style;
        final StringBuilder text = new StringBuilder();
        final List<Integer> slots = new ArrayList<>();
        float minX;
        float maxX;
        float lastEndX;

        SpanBuilder(int ascent, Style style, float startX) {
            this.ascent = ascent;
            this.style = style;
            this.minX = startX;
            this.maxX = startX;
            this.lastEndX = startX;
        }
    }

    private static final class PillBuilder {
        final int bgAscent;
        float minX;
        float maxX;

        PillBuilder(int bgAscent, float minX, float maxX) {
            this.bgAscent = bgAscent;
            this.minX = minX;
            this.maxX = maxX;
        }
    }

    static final class Pill {
        final int index;
        final int bgAscent;
        final float minX;
        final float maxX;

        Pill(int index, int bgAscent, float minX, float maxX) {
            this.index = index;
            this.bgAscent = bgAscent;
            this.minX = minX;
            this.maxX = maxX;
        }

        float width() {
            return Math.max(0.0f, maxX - minX);
        }
    }

    static final class FgGlyph {
        final int slot;
        final int cp;
        final Style style;
        final int textAscent;
        final float minX;
        final float maxX;
        int pillIndex = -1;

        FgGlyph(int slot, int cp, Style style, int textAscent, float minX, float maxX) {
            this.slot = slot;
            this.cp = cp;
            this.style = style;
            this.textAscent = textAscent;
            this.minX = minX;
            this.maxX = maxX;
        }
    }

    static final class TextSpan {
        final String text;
        final int ascent;
        final Style style;
        final float minX;
        final float maxX;
        final int[] slots;
        int pillIndex = -1;

        TextSpan(String text, int ascent, Style style, float minX, float maxX, int[] slots) {
            this.text = text;
            this.ascent = ascent;
            this.style = style;
            this.minX = minX;
            this.maxX = maxX;
            this.slots = slots;
        }

        float width() {
            return Math.max(0.0f, maxX - minX);
        }
    }

    private record Item(float minX, float maxX, TextSpan span, FgGlyph glyph) {
    }

    record PillDraw(int x, int topY, int width) {
    }

    record GlyphDraw(int cp, Style style, int x, int y) {
    }

    record DynamicLayout(List<PillDraw> pills, List<GlyphDraw> glyphs, List<OverlayDraw> labels) {
    }

    record ParsedBossBar(
            FormattedCharSequence seq,
            List<TextSpan> spans,
            List<Pill> pills,
            List<FgGlyph> fgGlyphs,
            boolean dynamicPillsReady
    ) {
    }

    record OverlayDraw(Component component, int x, int y) {
    }
}

