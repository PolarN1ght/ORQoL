package com.linguafranca.overlay;

import com.linguafranca.LinguaConfig;
import com.linguafranca.TextTranslator;
import com.linguafranca.core.LogOnce;

import com.linguafranca.render.BitmapOverlaySupport;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.util.ARGB;
import net.minecraft.util.FormattedCharSequence;

/**
 * 零偏移翻译动作栏文本（{@code Hud.extractOverlayMessage}）：
 * <ul>
 *   <li>兼容 Origin Realms 等服务器把多个 HUD 部件压进同一条动作栏的做法（例如中央 {@code minecraft:actionbar}
 *       提示 {@code Crouch to Exit} 与右下角 {@code minecraft:ruby_counter} 红宝石余额 {@code 124,028} 同框渲染）；</li>
 *   <li>仅提取默认字体与动作栏文本字体（{@code minecraft:default} / {@code uniform} / {@code actionbar} /
 *       {@code actionbar_line_2} / {@code actionbar_line_3} / {@code modal_actionbar} 及对应 {@code raised_fonts}）
 *       里的可见英文短语，把原字形槽位透明遮罩保留精确 advance，并在原居中位置与对应基线重绘中文；</li>
 *   <li>完全不触碰 {@code ruby_counter}、钓鱼进度条、PUA 图标与负空格偏移，保证同帧所有其他 HUD 部件 0 像素漂移。</li>
 * </ul>
 */
public final class ActionBarOverlay {
    private static final FontDescription DEFAULT_FONT = BitmapOverlaySupport.DEFAULT_FONT;
    private static final int ZERO_WIDTH_NON_JOINER = BitmapOverlaySupport.ZERO_WIDTH_NON_JOINER;
    private static final int OR_NEG_ONE = BitmapOverlaySupport.OR_NEG_ONE;
    private static final int VANILLA_ASCENT = BitmapOverlaySupport.VANILLA_ASCENT;

    private static final float MAX_WORD_GAP_PX = 6.5f;
    private static final float SPACE_INSERT_GAP_PX = 2.0f;
    private static final float MAX_ASCII_ADVANCE = 10.0f;
    private static final int MAX_PARSE_CACHE = 16;

    private static final BitmapOverlaySupport.DepthGuard OVERLAY_DEPTH = new BitmapOverlaySupport.DepthGuard();
    private static final BitmapOverlaySupport.DepthGuard RENDERING_DEPTH = new BitmapOverlaySupport.DepthGuard();
    private static final BitmapOverlaySupport.BoundedIdentityCache<Component, ParsedOverlay> PARSE_CACHE =
            new BitmapOverlaySupport.BoundedIdentityCache<>(MAX_PARSE_CACHE);

    private ActionBarOverlay() {
    }

    public static void enterOverlay() { OVERLAY_DEPTH.enter(); }
    public static void exitOverlay() { OVERLAY_DEPTH.exit(); }
    public static void resetOverlayDepth() { OVERLAY_DEPTH.reset(); }

    public static boolean compound(Component text) {
        if (text == null) return false;
        boolean[] parts = new boolean[2];
        text.visit((style, part) -> {
            var resolved = BitmapOverlaySupport.resolveMinecraftOrRaisedFont(style.getFont());
            if (resolved != null) {
                String path = resolved.basePath();
                if (path.contains("actionbar")) parts[0] = true;
                else if (!path.equals("default") && !path.equals("uniform")) parts[1] = true;
            }
            return java.util.Optional.empty();
        }, Style.EMPTY);
        return parts[0] && parts[1];
    }

    public static boolean enabled() {
        LinguaConfig cfg = TextTranslator.configRef();
        return cfg != null && cfg.enabled && !cfg.compatSafeMode
                && cfg.translateBossBar && !TextTranslator.autoTranslationSuppressed();
    }

    /**
     * 在 {@code Hud.extractOverlayMessage} 调用 {@code textWithBackdrop} 时接管动作栏翻译。
     * 返回 {@code true} 表示已完成零偏移重绘，调用方应取消原版绘制。
     */
    public static boolean tryRenderOverlay(
            GuiGraphicsExtractor gfx,
            Font font,
            Component text,
            int x,
            int y,
            int width,
            int color
    ) {
        if (!OVERLAY_DEPTH.isActive() || RENDERING_DEPTH.isActive()) {
            return false;
        }
        if (gfx == null || font == null || text == null || !enabled()) {
            return false;
        }
        if (!compound(text)) {
            return false;
        }
        try {
            ParsedOverlay parsed = getOrParse(font, text);
            if (parsed == null || parsed.spans.isEmpty()) {
                return false;
            }
            return renderZeroOffset(gfx, font, parsed, x, y, width, color);
        } catch (Throwable t) {
            LogOnce.warn("overlay.actionbar", "ActionBarOverlay render failed", t);
            return false;
        }
    }

    private static boolean renderZeroOffset(
            GuiGraphicsExtractor gfx,
            Font font,
            ParsedOverlay parsed,
            int x,
            int y,
            int width,
            int color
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
            if (maskedSlots == null) {
                maskedSlots = new BitSet();
                draws = new ArrayList<>(parsed.spans.size());
            }
            for (int slot : span.slots) {
                maskedSlots.set(slot);
            }
            int drawX = Math.round(x + span.minX + (span.width() - zhWidth) * 0.5f);
            int drawY = y + (VANILLA_ASCENT - span.ascent);
            draws.add(new OverlayDraw(zhComp, drawX, drawY));
        }
        if (draws == null || draws.isEmpty()) {
            return false;
        }

        FormattedCharSequence maskedSeq = BitmapOverlaySupport.maskSlots(parsed.seq, maskedSlots);

        RENDERING_DEPTH.enter();
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.options != null) {
                int bg = mc.options.getBackgroundColor(0.0F);
                if (bg != 0) {
                    int mul = ARGB.multiply(bg, color);
                    if (parsed.onlyTextSpans && draws.size() == 1) {
                        OverlayDraw single = draws.get(0);
                        int w = font.width(single.component);
                        gfx.fill(single.x - 2, single.y - 2, single.x + w + 2, single.y + 9 + 2, mul);
                    } else {
                        gfx.fill(x - 2, y - 2, x + width + 2, y + 9 + 2, mul);
                    }
                }
            }
            gfx.text(font, maskedSeq, x, y, color, true);
            for (OverlayDraw draw : draws) {
                gfx.text(font, draw.component, draw.x, draw.y, color, true);
            }
        } finally {
            RENDERING_DEPTH.exit();
        }
        return true;
    }

    /** 计算动作栏允许翻译的文本字体基线 ascent；非文本/图标/余额字体（如 ruby_counter）返回 Integer.MIN_VALUE 跳过。 */
    public static int actionBarTextAscent(FontDescription font) {
        BitmapOverlaySupport.ResolvedFont rf = BitmapOverlaySupport.resolveMinecraftOrRaisedFont(font);
        if (rf == null) {
            return Integer.MIN_VALUE;
        }
        int base = switch (rf.basePath()) {
            case "default", "uniform" -> VANILLA_ASCENT;
            case "actionbar", "boss_bar_1" -> 3;
            case "hud" -> 4;
            case "boss_bar_2", "boss_bar_3" -> 5;
            case "actionbar_line_2" -> -13;
            case "actionbar_line_3" -> -29;
            case "modal_actionbar" -> -12;
            case "menus/hud" -> -23;
            default -> Integer.MIN_VALUE;
        };
        return base == Integer.MIN_VALUE ? Integer.MIN_VALUE : base + rf.raiseOffset();
    }

    private static ParsedOverlay getOrParse(Font font, Component text) {
        if (PARSE_CACHE.containsKey(text)) {
            return PARSE_CACHE.get(text);
        }
        Font.Provider provider = BitmapOverlaySupport.glyphProvider(font);
        if (provider == null) {
            return null;
        }
        BitmapOverlaySupport.LiveAdvanceLookup live = new BitmapOverlaySupport.LiveAdvanceLookup(provider);
        ParsedOverlay parsed = parse(text.getVisualOrderText(), live::advance);
        PARSE_CACHE.put(text, parsed);
        return parsed;
    }

    public static ParsedOverlay parse(FormattedCharSequence seq, AdvanceLookup advances) {
        List<TextSpan> spans = new ArrayList<>();
        float[] cursorX = {0.0f};
        int[] slotIdx = {0};
        SpanBuilder[] holder = {null};
        boolean[] hasNonTextVisible = {false};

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
            if (adv < -2.0f && cp > 0x7E) {
                if (holder[0] != null) {
                    finishSpan(holder[0], spans);
                    holder[0] = null;
                }
                return true;
            }
            if (cp == ' '
                    || ((cp >= 0xF820 && cp <= 0xF82F) || (cp >= 0xEFE0 && cp <= 0xEFE7))
                            && adv > 0.0f && adv <= MAX_WORD_GAP_PX) {
                return true;
            }

            int ascent = actionBarTextAscent(font);
            boolean isAsciiText = ascent != Integer.MIN_VALUE
                    && ((cp >= 0x21 && cp <= 0x7E) || cp == '\u2019' || cp == '\u2018')
                    && adv > 0.0f && adv <= MAX_ASCII_ADVANCE;

            if (!isAsciiText) {
                if (adv > 0.0f && cp < 0xEFE0) {
                    hasNonTextVisible[0] = true;
                }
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
            b.text.append((cp == '\u2019' || cp == '\u2018') ? '\'' : (char) cp);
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
        return new ParsedOverlay(seq, spans, !hasNonTextVisible[0]);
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
        if (BitmapOverlaySupport.isClockLike(text) || TextTranslator.looksLikeCommandOrUrl(text)) {
            return false;
        }
        return BitmapOverlaySupport.hasAsciiLetterRun(text, 3);
    }

    private static String translateLabel(String text) {
        String local = TextTranslator.lookupLocalOnly(text);
        if (local != null && !local.isBlank() && !local.equalsIgnoreCase(text)) {
            return local;
        }
        return TextTranslator.translateHudSegment(text);
    }

    public interface AdvanceLookup {
        float advance(FontDescription font, int codePoint, boolean bold);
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

    public static final class TextSpan {
        public final String text;
        public final int ascent;
        public final Style style;
        public final float minX;
        public final float maxX;
        public final int[] slots;

        public TextSpan(String text, int ascent, Style style, float minX, float maxX, int[] slots) {
            this.text = text;
            this.ascent = ascent;
            this.style = style;
            this.minX = minX;
            this.maxX = maxX;
            this.slots = slots;
        }

        public float width() {
            return Math.max(0.0f, maxX - minX);
        }
    }

    public static final class ParsedOverlay {
        public final FormattedCharSequence seq;
        public final List<TextSpan> spans;
        public final boolean onlyTextSpans;

        public ParsedOverlay(FormattedCharSequence seq, List<TextSpan> spans, boolean onlyTextSpans) {
            this.seq = seq;
            this.spans = spans;
            this.onlyTextSpans = onlyTextSpans;
        }
    }

    private record OverlayDraw(Component component, int x, int y) {
    }
}
