package com.linguafranca;

import com.linguafranca.mixin.WynnDialogueTextRendererAccessor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.SpecialGlyphs;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;

/**
 * 解析并重绘服务器通过 Subtitle（2x 缩放）+ 自定义位图字体拼出来的世界内提示框。
 *
 * <p>例如 Origin Realms 的 {@code generated:block_tooltip/line1..8[_offset]} 与
 * {@code minecraft:tooltip_line1..3[_offset]}：
 * <ul>
 *   <li>多行内容压在同一条 Subtitle 组件里，靠不同字体的负 ascent 垂直分行；</li>
 *   <li>字符之间夹杂负/正空格（{@code U+EFE0..U+EFFF}）并在 {@code lineN} / {@code lineN_offset}
 *       之间交替，以在 2x 缩放下实现 1 GUI 像素精度的字距；</li>
 *   <li>紫色外框与半透明底色由 {@code U+E100..U+E11F} 切片字形拼出，宽度按英文写死；</li>
 *   <li>字体表里没有中文字形，直接替换会出方框或把字距/换行全打乱。</li>
 * </ul>
 *
 * <p>做法：按真实字体 advance 还原每个字形的 (行号, 1x GUI x 坐标)，重建每行文本与图标，
 * 走 {@link TextTranslator} 的 tooltip 车道翻译；至少有一行命中译文时，切回 1x GUI 缩放
 * 重绘同款紫色边框、中文译文与原版自定义图标，边框宽度随译文自动适配；尚未命中译文时
 * 返回 {@code false}，完全交回原版渲染。
 */
public final class BlockTooltipOverlay {
    /** 已出现中文后、仍单独残留的英文虚词。 */
    private static final java.util.regex.Pattern LEFTOVER = java.util.regex.Pattern.compile(
            "(?i)to|the|a|an|of|for|in|on|at|and|or|with|by|from|as|is|are|be|it|this|that|your|you");

    /** On/Off 是开关状态值，不能当英文虚词丢弃。 */
    private static boolean isStateWord(String s) {
        return "on".equalsIgnoreCase(s) || "off".equalsIgnoreCase(s);
    }

    private static final String GENERATED_NS = "generated";
    private static final String BLOCK_TOOLTIP_PREFIX = "block_tooltip/line";
    private static final String MINECRAFT_NS = "minecraft";
    private static final String LEGACY_TOOLTIP_PREFIX = "tooltip_line";
    private static final String OFFSET_SUFFIX = "_offset";

    private static final int MAX_LINE_INDEX = 32;
    private static final int BG_TILE_MIN = 0xE100;
    private static final int BG_TILE_MAX = 0xE11F;
    private static final int STRUCK_MIN = 0xE200;
    private static final int STRUCK_MAX = 0xE20B;
    private static final int SPACE_GLYPH_MIN = 0xEFE0;
    private static final int SPACE_GLYPH_MAX = 0xEFFF;
    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;

    /** 与 Origin Realms row_N_lines_R.png 纹理一致的底色与边框色。 */
    private static final int FILL_RGB = 0x100010;
    private static final int FILL_BASE_ALPHA = 0xF0;
    private static final int BORDER_RGB = 0x2E0057;
    private static final int BORDER_BASE_ALPHA = 0xF5;

    /**
     * Subtitle 在原版 Hud.extractTitle 中位于 (guiWidth/2, guiHeight/2)，以 2.0f 缩放画在 y=5：
     * baseline = 5 + 7 = 12；box top (ascent=6) -> 6*2 = 12；line1 text (ascent=4) -> 8*2 = 16；
     * 每行 ascent 递减 5 -> 行高 10 GUI px；底边 6 + rows*10。
     */
    private static final int BOX_TOP_Y = 12;
    private static final int FIRST_LINE_Y = 16;
    private static final int LINE_STEP_Y = 10;
    private static final int BOX_EXTRA_HEIGHT = 6;
    private static final int BOX_PAD_X = 5;
    private static final int MIN_BOX_WIDTH = 16;

    private static final float WORD_SPACE_GAP_PX = 2.5f;
    private static final float EXPLICIT_SPACE_GAP_PX = 2.0f;
    private static final float COLUMN_GAP_PX = 10.0f;
    private static final int MAX_EXPLICIT_GAP_PX = 64;
    private static final int MAX_LEFT_INDENT_PX = 16;
    private static boolean isJukebox(String title) {
        if (title == null) {
            return false;
        }
        String lower = title.trim().toLowerCase(java.util.Locale.ROOT);
        return lower.contains("jukebox") || lower.contains("record player");
    }

    private static final int GRADIENT_COLOR_DIST = 72;

    private static final FontDescription DEFAULT_FONT = new FontDescription.Resource(
            Identifier.withDefaultNamespace("default"));

    private static final ThreadLocal<Integer> SUBTITLE_DEPTH = ThreadLocal.withInitial(() -> 0);

    private static volatile Component lastChecked;
    private static volatile ParsedTooltip lastParsed;
    private static volatile String lastDiagSignature = "";

    private BlockTooltipOverlay() {
    }

    public static void enterSubtitle() {
        SUBTITLE_DEPTH.set(SUBTITLE_DEPTH.get() + 1);
    }

    public static void exitSubtitle() {
        int cur = SUBTITLE_DEPTH.get();
        SUBTITLE_DEPTH.set(cur > 1 ? cur - 1 : 0);
    }

    public static void resetSubtitleDepth() {
        SUBTITLE_DEPTH.set(0);
    }

    /**
     * 若当前正处于 {@code Hud.extractTitle} 的 subtitle 绘制阶段，且组件为自定义多行提示框，
     * 则尝试翻译并重绘。返回 {@code true} 表示已接管绘制，调用方应取消原版 {@code textWithBackdrop}。
     */
    public static boolean tryRenderSubtitle(GuiGraphicsExtractor gfx, Font font, Component text, int color) {
        if (SUBTITLE_DEPTH.get() <= 0 || gfx == null || font == null || text == null) {
            return false;
        }
        int alpha = (color >>> 24) & 0xFF;
        if (alpha < 4 || !TextTranslator.worldTooltipEnabled() || TextTranslator.autoTranslationSuppressed()) {
            return false;
        }
        try {
            ParsedTooltip parsed = parseCached(font, text);
            if (parsed == null) {
                return false;
            }
            return render(gfx, font, parsed, alpha);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static ParsedTooltip parseCached(Font font, Component text) {
        if (text == lastChecked) {
            return lastParsed;
        }
        Font.Provider provider = ((WynnDialogueTextRendererAccessor) font).lingua$getGlyphsProvider();
        ParsedTooltip parsed = provider == null ? null : parse(text, new LiveGlyphMetrics(provider));
        lastChecked = text;
        lastParsed = parsed;
        return parsed;
    }

    private static boolean render(GuiGraphicsExtractor gfx, Font font, ParsedTooltip parsed, int alpha) {
        int totalRows = parsed.totalRows;
        List<ResolvedRow> resolved = new ArrayList<>(totalRows);
        boolean anyTranslated = false;
        int maxRowWidth = 0;

        for (int line = 1; line <= totalRows; line++) {
            ParsedRow row = parsed.rows.get(line);
            if (row == null || row.parts.isEmpty()) {
                resolved.add(null);
                continue;
            }
            Set<String> protect = buildProtected(row);
            List<RenderOp> ops = new ArrayList<>(row.parts.size());
            int rowWidth = 0;
            String rowCtxText = plainRow(row);
            String titleCtx = plainRow(parsed.rows.get(1));
            String prevCtx = line > 1 ? plainRow(parsed.rows.get(line - 1)) : "";
            String nextCtx = line < totalRows ? plainRow(parsed.rows.get(line + 1)) : "";
            String[] sentence = isJukebox(titleCtx) ? null : sentenceParts(row, protect);
            int partIndex = 0;
            for (RowPart part : row.parts) {
                int currentPart = ++partIndex;
                if (part instanceof GapPart gap) {
                    ops.add(new GapOp(gap.pixels));
                    rowWidth += gap.pixels;
                } else if (part instanceof IconPart icon) {
                    int w = Math.max(0, Math.round(icon.widthGuiPx));
                    Component iconComp = Component.literal(new String(Character.toChars(icon.codePoint)))
                            .setStyle(icon.color == null
                                    ? Style.EMPTY.withFont(icon.font)
                                    : Style.EMPTY.withFont(icon.font).withColor(icon.color));
                    ops.add(new IconOp(iconComp, w, icon.localY));
                    rowWidth += w;
                } else if (part instanceof SymbolPart sym) {
                    String symTrim = sym.text == null ? "" : sym.text.trim();
                    // 符号段里也可能夹着英文虚词（服务端把 " to " 单独放在一个 symbol run 里），
                    // 相邻段已出中文时直接丢弃。
                    if (anyTranslated && !symTrim.isEmpty() && !isStateWord(symTrim)
                            && LEFTOVER.matcher(symTrim).matches()) {
                        continue;
                    }
                    Component symComp = Component.literal(sym.text).setStyle(sym.style);
                    int w = font.width(symComp);
                    ops.add(new TextOp(symComp, w));
                    rowWidth += w;
                } else if (part instanceof TextPart tp) {
                    String original = tp.text;
                    String rendered = original;
                    if (sentence != null) {
                        rendered = sentence[currentPart - 1];
                        if (!original.equals(rendered)) anyTranslated = true;
                        if (rendered.isEmpty()) continue;
                    } else if (!tp.obfuscated) {
                        String trimmed = original.trim();
                        if (!trimmed.isEmpty()
                                && !protect.contains(trimmed)
                                && !NameGuard.isKnownName(trimmed)) {
                            String zh;
                                // 唱片机里 Playing: 表示“正在播放”，不是“正在游玩”。
                                // 同一份 world panel 的 player status 仍使用默认译法。
                                if (isJukebox(titleCtx) && trimmed.equalsIgnoreCase("Playing:")) {
                                    zh = "正在播放：";
                                } else {
                                    zh = com.orqol.lang.HudText.worldPart(rowCtxText, trimmed);
                                    if (zh == null) zh = TextTranslator.translateTooltipSegment(trimmed, protect);
                                }
                            if (zh != null && !zh.equals(trimmed)) {
                                rendered = preserveEdgeSpaces(original, trimmed, zh);
                                anyTranslated = true;
                            } else if (anyTranslated && !isStateWord(trimmed)
                                    && LEFTOVER.matcher(trimmed).matches()) {
                                // 服务端把提示行切成多段，同段里的英文虚词（to / the / of …）单独查不到；
                                // 相邻段已译成中文时，这些孤立虚词直接丢弃，避免中英混杂。
                                // On/Off 是开关状态值，不能按虚词丢弃（否则 "Loop: On" 只剩 "循环："）。
                                rendered = "";
                            }
                        }
                    }
                    if (sentence == null && rendered != null && !rendered.isEmpty()
                            && rendered.chars().anyMatch(ch -> ch >= '\u3400' && ch <= '\u9fff')
                            && rendered.chars().anyMatch(ch -> (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z'))) {
                        String fixed = com.orqol.lang.Lang.scrubLeftoverEnglish(rendered);
                        if (fixed != null) {
                            rendered = fixed;
                        }
                    }
                    Component comp = buildTextComponent(rendered, tp);
                    int w = font.width(comp);
                    ops.add(new TextOp(comp, w));
                    rowWidth += w;
                }
            }
            // 行级兜底：逐段翻译会留下英文残词（"Right-Click" / "to" / "Purchase" 中 "to"
            // 单独查不到而残留），整行再翻一次并合并成一个文字段，避免中英混杂。
            String rowText = rowCtxText;
            boolean rowAlreadyTranslated = false;
            boolean rowStillHasEnglish = false;
            boolean rowHasIconPart = false;
            for (RenderOp op : ops) {
                if (op instanceof IconOp) {
                    rowHasIconPart = true;
                }
                if (op instanceof TextOp textOp) {
                    String text = textOp.component().getString();
                    if (hasPrivateGlyph(text)) {
                        rowHasIconPart = true;
                    }
                    if (text.chars().anyMatch(ch -> ch >= '\u3400' && ch <= '\u9fff')) {
                        rowAlreadyTranslated = true;
                    }
                    if (text.chars().anyMatch(ch -> (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z'))) {
                        rowStillHasEnglish = true;
                    }
                }
            }
            // 行内带图标时不能像以前那样完全跳过兜底：右键/左键提示常被拆成
            // "- Right-Click to " + "Place" 两个 style run，前半段单独查不到，
            // 后半段直接命中“放置”，结果只留下前半截英文。这里用去掉私有区字形
            // 的整行文本查词，替换时仍保留 IconOp，避免图标被重新染色。
            if (rowHasIconPart) {
                rowText = withoutPrivateGlyphs(rowText);
            }
            // 只有“逐段译完后仍残留英文”才做行级重译。整行已经全中文时保留逐段 TextOp，
            // 否则会把白标题/灰说明/青操作行的颜色压成同一段样式，也会丢掉原有间距。
            // 渔获行（Bass (60 cm)）的鱼名与尺寸是两个独立样式段。
            // 行级兜底会按“最长文字段”选一种颜色重画整行，导致鱼名被尺寸的灰色吞掉；
            // 即使尺寸暂时没译出，也保留每一段自己的颜色，等模板把尺寸译成中文。
            String stockRowZh = com.orqol.lang.Lang.stockLineTranslation(rowText.trim());
            if (stockRowZh == null) {
                stockRowZh = com.orqol.lang.Lang.editionLineTranslation(rowText.trim());
            }
            if (stockRowZh == null) {
                stockRowZh = com.orqol.lang.Lang.petUseTranslation(rowText.trim());
            }
            if (stockRowZh == null) {
                stockRowZh = com.orqol.lang.Lang.otherFormulaTranslation(rowText.trim());
            }
            // A split row can miss on every part. Resolve only a known whole label,
            // and do not join protected fields, song information or obfuscated runs.
            if (stockRowZh == null && rowStillHasEnglish && !rowAlreadyTranslated && !isJukebox(titleCtx)
                    && row.parts.stream().noneMatch(p -> p instanceof TextPart t &&
                        (t.obfuscated || protect.contains(t.text.trim()) || NameGuard.isKnownName(t.text.trim())))) {
                stockRowZh = com.orqol.lang.HudText.worldRow(rowText.trim());
            }
            if (sentence == null && ((rowStillHasEnglish && rowAlreadyTranslated
                    && !com.orqol.lang.Lang.isCatchSizeLine(rowCtxText))
                    || stockRowZh != null)) {
                String rowTrimmed = rowText.trim();
                String rowZh;
                if (stockRowZh != null) {
                    // The per-part pass already turned "left" into 左手. Resolve the
                    // complete stock phrase before that can become the only text.
                    rowZh = stockRowZh;
                } else {
                        rowZh = rowTrimmed.isEmpty() ? null
                                : TextTranslator.translateTooltipSegment(rowTrimmed, protect);
                }
                boolean zhHasLetters = rowZh != null
                        && rowZh.chars().anyMatch(ch -> (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z'));
                if (rowZh != null && !rowZh.equals(rowTrimmed) && !zhHasLetters) {
                    // 行级替换时丢掉所有文字段（避免重复），但把整行译文插到**第一个文字段原来的位置**，
                    // 而不是追加到整行末尾；否则前置 GapOp 会把译文顶出缩进。
                    // 样式取最长的文字段，并保留它的渐变表（不能只取单一 color）。
                    TextPart stylePart = null;
                    for (RowPart part : row.parts) {
                        if (part instanceof TextPart tp3
                                && (stylePart == null || tp3.text.length() > stylePart.text.length())) {
                            stylePart = tp3;
                        }
                    }
                    String rowRendered = preserveEdgeSpaces(rowText, rowTrimmed, rowZh);
                    // 动作行的前半段（"- Right-Click to "，浅蓝）和动作词
                    // （"Place"，深蓝）是两个 style run。整行兜底若只用最长
                    // 文字段的样式重画，动作词会被染成前缀的浅蓝色。
                    // 找到最后一个纯英文文字段，按它的译文拆出尾部，分别保留
                    // 前缀和动作词原来的颜色。
                    TextPart tailPart = null;
                    for (int i = row.parts.size() - 1; i >= 0; i--) {
                        if (row.parts.get(i) instanceof TextPart candidate
                                && !candidate.text.isBlank()
                                && candidate.text.chars().anyMatch(ch ->
                                    (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z'))
                                && candidate.text.chars().noneMatch(ch ->
                                    ch >= '\u3400' && ch <= '\u9fff')) {
                            tailPart = candidate;
                            break;
                        }
                    }
                    String tailZh = null;
                    if (tailPart != null) {
                        String tailTrimmed = tailPart.text.trim();
                        if (!tailTrimmed.isEmpty()) {
                            tailZh = TextTranslator.translateTooltipSegment(tailTrimmed, protect);
                        }
                    }
                    boolean splitTail = tailZh != null
                            && !tailZh.isBlank()
                            && !tailZh.equals(rowRendered)
                            && rowRendered.endsWith(tailZh)
                            && rowRendered.length() > tailZh.length();
                    TextPart prefixPart = stylePart == null
                            ? new TextPart(rowRendered, null, null, false, false, false, false, false)
                            : new TextPart(rowRendered, stylePart.color(), stylePart.gradientRgb(),
                                stylePart.bold(), stylePart.italic(), stylePart.underlined(),
                                stylePart.strikethrough(), stylePart.obfuscated());
                    Component rowComp;
                    Component prefixComp = null;
                    int prefixWidth = 0;
                    if (splitTail) {
                        String prefixRendered = rowRendered.substring(0, rowRendered.length() - tailZh.length());
                        TextPart prefixStyle = new TextPart(prefixRendered, prefixPart.color(),
                                prefixPart.gradientRgb(), prefixPart.bold(), prefixPart.italic(),
                                prefixPart.underlined(), prefixPart.strikethrough(),
                                prefixPart.obfuscated());
                        prefixComp = buildTextComponent(prefixRendered, prefixStyle);
                        prefixWidth = font.width(prefixComp);
                        rowComp = buildTextComponent(tailZh, tailPart);
                    } else {
                        rowComp = buildTextComponent(rowRendered, prefixPart);
                    }
                    int rowCompWidth = font.width(rowComp);
                    List<RenderOp> kept = new ArrayList<>();
                    int newWidth = 0;
                    boolean inserted = false;
                    for (RenderOp op : ops) {
                        if (op instanceof TextOp) {
                            if (!inserted) {
                                if (splitTail) {
                                    kept.add(new TextOp(prefixComp, prefixWidth));
                                    newWidth += prefixWidth;
                                }
                                kept.add(new TextOp(rowComp, rowCompWidth));
                                newWidth += rowCompWidth;
                                inserted = true;
                            }
                            continue;
                        }
                        if (op instanceof IconOp iconOp) {
                            kept.add(iconOp);
                            newWidth += iconOp.width();
                        } else if (op instanceof GapOp gapOp) {
                            kept.add(gapOp);
                            newWidth += gapOp.pixels();
                        }
                    }
                    if (!inserted) {
                        if (splitTail) {
                            kept.add(new TextOp(prefixComp, prefixWidth));
                            newWidth += prefixWidth;
                        }
                        kept.add(new TextOp(rowComp, rowCompWidth));
                        newWidth += rowCompWidth;
                    }
                    ops.clear();
                    ops.addAll(kept);
                    rowWidth = newWidth;
                    anyTranslated = true;
                }
            }            // 最后再扫一遍：任何仍是孤立英文虚词的文字段都删掉（防止它藏在别的 part 类型里）。
            boolean rowHasCjkNow = false;
            for (RenderOp op : ops) {
                if (op instanceof TextOp textOp && textOp.component().getString().chars()
                        .anyMatch(ch -> ch >= '\u3400' && ch <= '\u9fff')) {
                    rowHasCjkNow = true;
                    break;
                }
            }
            if (rowHasCjkNow) {
                List<RenderOp> cleaned = new ArrayList<>();
                int cleanedWidth = 0;
                for (RenderOp op : ops) {
                    if (op instanceof TextOp textOp) {
                        String raw = textOp.component().getString();
                        String s = raw.trim();
                        if (!s.isEmpty() && LEFTOVER.matcher(s).matches()) {
                            continue;
                        }
                        // 无条件按整词清洗：中文串里残留的 to/the/of… 一律抹掉并重算宽度。
                        if (raw.chars().anyMatch(ch -> (ch >= '\u3400' && ch <= '\u9fff'))
                                && raw.chars().anyMatch(ch -> (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z'))) {
                            String fixed = com.orqol.lang.Lang.scrubLeftoverEnglish(raw);
                            if (fixed != null && !fixed.equals(raw)) {
                                Component fixedComp = Component.literal(fixed).setStyle(textOp.component().getStyle());
                                int fixedWidth = font.width(fixedComp);
                                cleaned.add(new TextOp(fixedComp, fixedWidth));
                                cleanedWidth += fixedWidth;
                                continue;
                            }
                        }
                        // 兜底：中文串里夹着的孤立英文虚词（"左键点击 to选择气球"）直接抹掉。
                        if (raw.chars().anyMatch(ch -> ch >= '\u3400' && ch <= '\u9fff')
                                && raw.chars().anyMatch(ch -> (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z'))) {
                            String fixed = raw.replaceAll("(?i)\\s*\\b(to|the|of|for|in|on|at|and|or|with|by|from|as|is|are|be)\\b\\s*", " ");
                            if (!fixed.equals(raw)) {
                                Component fixedComp = Component.literal(fixed).setStyle(textOp.component().getStyle());
                                int fixedWidth = font.width(fixedComp);
                                cleaned.add(new TextOp(fixedComp, fixedWidth));
                                cleanedWidth += fixedWidth;
                                continue;
                            }
                        }
                    }
                    cleaned.add(op);
                    if (op instanceof TextOp textOp2) {
                        cleanedWidth += textOp2.width();
                    } else if (op instanceof IconOp iconOp) {
                        cleanedWidth += iconOp.width();
                    } else if (op instanceof GapOp gapOp) {
                        cleanedWidth += gapOp.pixels();
                    }
                }
                if (cleaned.size() != ops.size()) {
                    ops.clear();
                    ops.addAll(cleaned);
                    rowWidth = cleanedWidth;
                }
            }            int indent = (parsed.hasBackground && !row.centered) ? row.leftIndentPx : 0;
            if (rowWidth + indent > maxRowWidth) {
                maxRowWidth = rowWidth + indent;
            }
            resolved.add(new ResolvedRow(line, ops, rowWidth, row.centered, indent));
        }

        if (TextTranslator.debugMetricsEnabled()) {
            logDebugOnce(parsed, anyTranslated);
        }
        if (!anyTranslated) {
            return false;
        }

        int whiteWithAlpha = (alpha << 24) | 0x00FFFFFF;
        gfx.pose().pushMatrix();
        try {
            // Hud.extractTitle 在调用 subtitle 前已 translate(guiW/2, guiH/2) 并 scale(2, 2)，
            // 这里乘 0.5 回到精确的 1x GUI 像素坐标（原点即准星中心）。
            gfx.pose().scale(0.5f, 0.5f);

            int boxWidth = Math.max(MIN_BOX_WIDTH, maxRowWidth + BOX_PAD_X * 2);
            int halfScreen = gfx.guiWidth() / 2;
            int minLeft = -halfScreen + 4;
            int maxLeft = halfScreen - 4 - boxWidth;
            int boxLeft = -boxWidth / 2;
            if (maxLeft >= minLeft) {
                boxLeft = Math.max(minLeft, Math.min(maxLeft, boxLeft));
            } else {
                boxLeft = minLeft;
            }

            if (parsed.hasBackground) {
                int boxHeight = BOX_EXTRA_HEIGHT + totalRows * LINE_STEP_Y;
                int fillAlpha = (FILL_BASE_ALPHA * alpha) / 255;
                int borderAlpha = (BORDER_BASE_ALPHA * alpha) / 255;
                int fillColor = (fillAlpha << 24) | FILL_RGB;
                int borderColor = (borderAlpha << 24) | BORDER_RGB;
                gfx.fill(boxLeft + 1, BOX_TOP_Y + 1,
                        boxLeft + boxWidth - 1, BOX_TOP_Y + boxHeight - 1, fillColor);
                gfx.outline(boxLeft, BOX_TOP_Y, boxWidth, boxHeight, borderColor);
            }

            for (ResolvedRow row : resolved) {
                if (row == null) {
                    continue;
                }
                int lineY = FIRST_LINE_Y + (row.lineIndex - 1) * LINE_STEP_Y;
                int drawX;
                if (!parsed.hasBackground) {
                    drawX = -row.width / 2;
                } else if (row.centered) {
                    drawX = boxLeft + (boxWidth - row.width) / 2;
                } else {
                    drawX = boxLeft + BOX_PAD_X + row.indentPx;
                }
                for (RenderOp op : row.ops) {
                    if (op instanceof GapOp gap) {
                        drawX += gap.pixels;
                    } else if (op instanceof TextOp txt) {
                        gfx.text(font, txt.component, drawX, lineY, whiteWithAlpha, true);
                        drawX += txt.width;
                    } else if (op instanceof IconOp icon) {
                        gfx.pose().pushMatrix();
                        gfx.pose().translate(drawX, lineY);
                        gfx.pose().scale(2.0f, 2.0f);
                        gfx.text(font, icon.component, 0, icon.localY, whiteWithAlpha, false);
                        gfx.pose().popMatrix();
                        drawX += icon.width;
                    }
                }
            }
        } finally {
            gfx.pose().popMatrix();
        }
        return true;
    }

    /** 按像素宽度把一句中文切成多行（同级样式）。 */
    private static java.util.List<String> splitByWidth(Font font, String text, Style style, int cap) {
        java.util.List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            sb.append(c);
            Component probe = Component.literal(sb.toString()).setStyle(style);
            if (font.width(probe) > cap && sb.length() > 1) {
                sb.setLength(sb.length() - 1);
                out.add(sb.toString());
                sb.setLength(0);
                sb.append(c);
            }
        }
        if (sb.length() > 0) {
            out.add(sb.toString());
        }
        return out;
    }
    // A small explicit gap between differently coloured words represents a space
    // in the lookup key only. The renderer still draws the original GapOp.
    static String[] sentenceParts(ParsedRow row, Set<String> protect) {
        List<String> runs = new ArrayList<>();
        boolean gap = false, boundary = false;
        for (RowPart part : row.parts) {
            if (part instanceof TextPart t) {
                if (boundary || t.obfuscated || protect.contains(t.text.trim())
                        || NameGuard.isKnownName(t.text.trim()) || hasPrivateGlyph(t.text)) return null;
                runs.add((gap ? " " : "") + t.text);
                gap = false;
            } else if (!runs.isEmpty()) {
                if (part instanceof GapPart g && g.pixels > 0 && g.pixels < COLUMN_GAP_PX) gap = true;
                else boundary = true;
            }
        }
        String line = String.join("", runs);
        if (line.indexOf(' ') < 0 || com.orqol.lang.Lang.isCatchSizeLine(line)
                || com.orqol.lang.Lang.isSongLineText(line) || TextTranslator.isTooltipAuthor(line)
                || TextTranslator.isMusicAuthor(line) || TextTranslator.isSongTitle(line)) return null;
        // Structured fields (owner, click action, stock) already have semantic style boundaries.
        String zh = com.orqol.lang.HudText.worldRow(line);
        if (zh != null && runs.size() > 1 && com.orqol.lang.HudText.worldPart(line, runs.getFirst().trim()) != null)
            return null;
        if (zh == null) zh = com.orqol.lang.HudText.worldSentence(line);
        if (zh == null && (!line.matches("[ -~]+") || line.contains(":") || line.contains("/"))) return null;
        List<String> mapped = zh == null ? runs : com.orqol.lang.HudText.worldRuns(runs, zh);
        String[] result = new String[row.parts.size()];
        for (int i = 0, j = 0; i < row.parts.size(); i++) {
            if (row.parts.get(i) instanceof TextPart t) {
                String segment = mapped.get(j++);
                if (zh != null && i > 0 && row.parts.get(i - 1) instanceof GapPart) segment = segment.stripLeading();
                if (zh != null && i + 1 < row.parts.size() && row.parts.get(i + 1) instanceof GapPart)
                    segment = segment.stripTrailing();
                result[i] = zh == null ? t.text : segment;
            }
        }
        return result;
    }

    private static Set<String> buildProtected(ParsedRow row) {
        StringBuilder sb = new StringBuilder();
        for (RowPart part : row.parts) {
            if (part instanceof TextPart tp) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(tp.text);
            }
        }
        if (sb.length() == 0) {
            return Set.of();
        }
        Set<String> out = new HashSet<>();
        try {
            out.addAll(NameGuard.protectedTokens(sb.toString()));
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String preserveEdgeSpaces(String original, String trimmed, String translated) {
        int lead = original.indexOf(trimmed);
        if (lead < 0) {
            return translated;
        }
        int tailStart = lead + trimmed.length();
        if (lead == 0 && tailStart == original.length()) {
            return translated;
        }
        return original.substring(0, lead) + translated + original.substring(tailStart);
    }

    private static Component buildTextComponent(String text, TextPart tp) {
        Style base = Style.EMPTY
                .withFont(DEFAULT_FONT)
                .withBold(tp.bold)
                .withItalic(tp.italic)
                .withUnderlined(tp.underlined)
                .withStrikethrough(tp.strikethrough)
                .withObfuscated(tp.obfuscated);
        if (tp.gradientRgb == null || tp.gradientRgb.length < 2) {
            if (tp.color != null) {
                base = base.withColor(tp.color);
            }
            return Component.literal(text).setStyle(base);
        }
        int[] codePoints = text.codePoints().toArray();
        int visibleCount = 0;
        for (int cp : codePoints) {
            if (!Character.isWhitespace(cp)) {
                visibleCount++;
            }
        }
        if (visibleCount <= 1) {
            return Component.literal(text).setStyle(base.withColor(TextColor.fromRgb(tp.gradientRgb[0])));
        }
        MutableComponent root = Component.empty();
        int[] palette = tp.gradientRgb;
        int visIdx = 0;
        for (int cp : codePoints) {
            String ch = new String(Character.toChars(cp));
            if (Character.isWhitespace(cp)) {
                root.append(Component.literal(ch).setStyle(base));
                continue;
            }
            float t = (float) visIdx / (float) (visibleCount - 1);
            int rgb = samplePalette(palette, t);
            root.append(Component.literal(ch).setStyle(base.withColor(TextColor.fromRgb(rgb))));
            visIdx++;
        }
        return root;
    }

    private static int samplePalette(int[] palette, float t) {
        if (t <= 0.0f) {
            return palette[0];
        }
        if (t >= 1.0f) {
            return palette[palette.length - 1];
        }
        float scaled = t * (palette.length - 1);
        int lo = (int) scaled;
        int hi = Math.min(palette.length - 1, lo + 1);
        float f = scaled - lo;
        int c0 = palette[lo];
        int c1 = palette[hi];
        int r = Math.round(((c0 >> 16) & 0xFF) * (1.0f - f) + ((c1 >> 16) & 0xFF) * f);
        int g = Math.round(((c0 >> 8) & 0xFF) * (1.0f - f) + ((c1 >> 8) & 0xFF) * f);
        int b = Math.round((c0 & 0xFF) * (1.0f - f) + (c1 & 0xFF) * f);
        return (r << 16) | (g << 8) | b;
    }

    /** 去掉服务端图标字体字形，用于行级查词；图标本身仍由 IconOp 保留。 */
    private static String withoutPrivateGlyphs(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '\uE000' && c <= '\uF8FF') || c == '\uFFD0'
                    || (c >= '\uA000' && c <= '\uA4CF')
                    || (c >= '\uA880' && c <= '\uA8DF')
                    || (c >= '\uAC00' && c <= '\uD7AF')) {
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    private static boolean hasPrivateGlyph(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '\uE000' && c <= '\uF8FF') || c == '\uFFD0'
                    || (c >= '\uA000' && c <= '\uA4CF')
                    || (c >= '\uA880' && c <= '\uA8DF')
                    || (c >= '\uAC00' && c <= '\uD7AF')) {
                return true;
            }
        }
        return false;
    }

    private static void logDebugOnce(ParsedTooltip parsed, boolean anyTranslated) {
        StringBuilder sig = new StringBuilder();
        sig.append(parsed.hasBackground ? "box" : "plain").append('#').append(parsed.totalRows);
        for (Map.Entry<Integer, ParsedRow> e : parsed.rows.entrySet()) {
            sig.append('|').append(e.getKey()).append(':');
            for (RowPart p : e.getValue().parts) {
                if (p instanceof TextPart tp) {
                    sig.append(tp.text);
                } else if (p instanceof IconPart ic) {
                    sig.append(String.format("[U+%04X]", ic.codePoint));
                } else if (p instanceof SymbolPart sp) {
                    sig.append(sp.text);
                } else if (p instanceof GapPart) {
                    sig.append(' ');
                }
            }
        }
        String s = sig.toString();
        if (!s.equals(lastDiagSignature)) {
            lastDiagSignature = s;
            System.out.println("[lingua] block_tooltip translated=" + anyTranslated + " " + s);
        }
    }

    // ---- 字体识别与组件解析（包级可见，便于离线单测） ----

    static FontLine parseTooltipFont(FontDescription source) {
        if (!(source instanceof FontDescription.Resource res)) {
            return null;
        }
        Identifier id = res.id();
        String ns = id.getNamespace();
        String path = id.getPath();
        boolean blockTooltip;
        String tail;
        if (GENERATED_NS.equals(ns) && path.startsWith(BLOCK_TOOLTIP_PREFIX)) {
            blockTooltip = true;
            tail = path.substring(BLOCK_TOOLTIP_PREFIX.length());
        } else if (MINECRAFT_NS.equals(ns) && path.startsWith(LEGACY_TOOLTIP_PREFIX)) {
            blockTooltip = false;
            tail = path.substring(LEGACY_TOOLTIP_PREFIX.length());
        } else {
            return null;
        }
        boolean offset = tail.endsWith(OFFSET_SUFFIX);
        String num = offset ? tail.substring(0, tail.length() - OFFSET_SUFFIX.length()) : tail;
        if (num.isEmpty() || num.length() > 2) {
            return null;
        }
        int line = 0;
        for (int i = 0; i < num.length(); i++) {
            char c = num.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
            line = line * 10 + (c - '0');
        }
        if (line < 1 || line > MAX_LINE_INDEX) {
            return null;
        }
        FontDescription baseFont = offset
                ? new FontDescription.Resource(Identifier.fromNamespaceAndPath(
                        ns, (blockTooltip ? BLOCK_TOOLTIP_PREFIX : LEGACY_TOOLTIP_PREFIX) + line))
                : source;
        return new FontLine(line, offset, blockTooltip, baseFont);
    }

    static ParsedTooltip parse(Component text, GlyphMetrics metrics) {
        if (text == null || metrics == null) {
            return null;
        }
        Map<Integer, List<PlacedGlyph>> byLine = new TreeMap<>();
        float[] pen = {0.0f};
        boolean[] sawTooltipFont = {false};
        boolean[] sawUnknownVisible = {false};
        boolean[] hasBackground = {false};
        int[] bgRows = {0};
        float[] bgMinX = {Float.POSITIVE_INFINITY};
        float[] bgMaxX = {Float.NEGATIVE_INFINITY};
        boolean[] sawExplicitSpace = {false};
        int[] seqOrder = {0};

        text.getVisualOrderText().accept((index, style, cp) -> {
            Style resolved = style == null ? Style.EMPTY : style;
            FontDescription fontDesc = resolved.getFont();
            FontLine fl = parseTooltipFont(fontDesc);
            if (fl != null) {
                sawTooltipFont[0] = true;
            }
            float adv = metrics.rawAdvance(fontDesc, cp, resolved.isBold());
            if (isInvisibleSpace(fontDesc, cp, metrics)) {
                if (cp == ' ' || cp == '\u00A0') {
                    sawExplicitSpace[0] = true;
                }
                pen[0] += adv;
                return true;
            }
            if (fl == null) {
                sawUnknownVisible[0] = true;
                return false;
            }
            if (fl.blockTooltip && cp >= BG_TILE_MIN && cp <= BG_TILE_MAX) {
                hasBackground[0] = true;
                int offset = cp - BG_TILE_MIN;
                int rowsForTile = (offset / 4) + 1;
                if (rowsForTile > bgRows[0]) {
                    bgRows[0] = rowsForTile;
                }
                float tileLeft = pen[0] * 2.0f;
                float tileWidth = (offset % 4 == 3) ? 3.0f : 2.0f;
                if (tileLeft < bgMinX[0]) {
                    bgMinX[0] = tileLeft;
                }
                if (tileLeft + tileWidth > bgMaxX[0]) {
                    bgMaxX[0] = tileLeft + tileWidth;
                }
                pen[0] += adv;
                return true;
            }

            float xGui = pen[0] * 2.0f + (fl.offset ? 1.0f : 0.0f);
            boolean spaceBefore = sawExplicitSpace[0];
            sawExplicitSpace[0] = false;

            int effectiveCp = cp;
            boolean struck = resolved.isStrikethrough();
            GlyphKind kind;
            float wGui;
            FontDescription iconFont = null;
            int iconLocalY = 0;

            if (fl.blockTooltip && cp >= STRUCK_MIN && cp <= STRUCK_MAX) {
                effectiveCp = decodeStruck(cp);
                struck = true;
                kind = GlyphKind.ASCII;
                wGui = effectiveCp == ',' || effectiveCp == '.' ? 2.0f : 6.0f;
            } else if (cp >= 0x21 && cp <= 0x7E) {
                kind = GlyphKind.ASCII;
                wGui = metrics.defaultAdvance(cp, resolved.isBold());
            } else if (isAsciiSheetSymbol(cp)) {
                kind = GlyphKind.SYMBOL;
                wGui = metrics.defaultAdvance(cp, resolved.isBold());
            } else {
                kind = GlyphKind.ICON;
                iconFont = fl.baseFont;
                wGui = metrics.iconWidthGuiPx(fl.baseFont, cp);
                iconLocalY = metrics.iconLocalY(fl.baseFont, fl.lineIndex);
            }

            byLine.computeIfAbsent(fl.lineIndex, k -> new ArrayList<>())
                    .add(new PlacedGlyph(
                            seqOrder[0]++,
                            effectiveCp,
                            kind,
                            xGui,
                            wGui,
                            resolved.getColor(),
                            resolved.isBold(),
                            resolved.isItalic(),
                            resolved.isUnderlined(),
                            struck,
                            resolved.isObfuscated(),
                            spaceBefore,
                            iconFont,
                            iconLocalY));
            pen[0] += adv;
            return true;
        });

        if (!sawTooltipFont[0] || sawUnknownVisible[0] || byLine.isEmpty()) {
            return null;
        }

        int maxLine = bgRows[0];
        float globalMinContentX = Float.POSITIVE_INFINITY;
        Map<Integer, float[]> rowBounds = new HashMap<>();
        for (Map.Entry<Integer, List<PlacedGlyph>> entry : byLine.entrySet()) {
            int line = entry.getKey();
            if (line > maxLine) {
                maxLine = line;
            }
            List<PlacedGlyph> raw = entry.getValue();
            raw.sort(Comparator.comparingDouble((PlacedGlyph g) -> g.xGui).thenComparingInt(g -> g.order));
            List<PlacedGlyph> glyphs = mergeFakeBold(raw);
            entry.setValue(glyphs);
            if (!glyphs.isEmpty()) {
                float minX = glyphs.get(0).xGui;
                float maxX = minX;
                for (PlacedGlyph g : glyphs) {
                    float end = g.xGui + g.wGui;
                    if (end > maxX) {
                        maxX = end;
                    }
                }
                rowBounds.put(line, new float[]{minX, maxX});
                if (minX < globalMinContentX) {
                    globalMinContentX = minX;
                }
            }
        }
        if (maxLine <= 0) {
            return null;
        }

        boolean validBg = hasBackground[0] && bgMaxX[0] > bgMinX[0];
        float bgCenter = validBg ? (bgMinX[0] + bgMaxX[0]) * 0.5f : 0.0f;
        float bgWidth = validBg ? (bgMaxX[0] - bgMinX[0]) : 0.0f;

        Map<Integer, ParsedRow> rows = new TreeMap<>();
        for (Map.Entry<Integer, List<PlacedGlyph>> entry : byLine.entrySet()) {
            int line = entry.getKey();
            List<PlacedGlyph> glyphs = entry.getValue();
            if (glyphs.isEmpty()) {
                continue;
            }
            float[] bounds = rowBounds.get(line);
            float rowMin = bounds[0];
            float rowMax = bounds[1];
            float rowW = rowMax - rowMin;
            boolean centered = !validBg
                    || (rowW < bgWidth - 16.0f
                            && Math.abs(((rowMin + rowMax) * 0.5f) - bgCenter) <= 2.5f
                            && (rowMin - bgMinX[0]) > 8.0f);
            int leftIndent = 0;
            if (validBg && !centered && Float.isFinite(globalMinContentX)) {
                int delta = Math.round(rowMin - globalMinContentX);
                if (delta > 1 && delta <= MAX_LEFT_INDENT_PX) {
                    leftIndent = delta;
                }
            }
            rows.put(line, new ParsedRow(assembleRowParts(glyphs), centered, leftIndent));
        }

        return rows.isEmpty() ? null : new ParsedTooltip(rows, maxLine, hasBackground[0]);
    }

    private static List<PlacedGlyph> mergeFakeBold(List<PlacedGlyph> sorted) {
        if (sorted.size() <= 1) {
            return sorted;
        }
        List<PlacedGlyph> out = new ArrayList<>(sorted.size());
        for (PlacedGlyph curr : sorted) {
            if (!out.isEmpty()) {
                PlacedGlyph prev = out.get(out.size() - 1);
                float dx = curr.xGui - prev.xGui;
                if (prev.kind != GlyphKind.ICON
                        && curr.kind == prev.kind
                        && curr.cp == prev.cp
                        && sameColor(prev.color, curr.color)
                        && prev.bold == curr.bold
                        && prev.italic == curr.italic
                        && prev.strikethrough == curr.strikethrough
                        && prev.underlined == curr.underlined
                        && dx >= 0.5f && dx <= 1.2f) {
                    out.set(out.size() - 1, prev.withBold(prev.wGui + 1.0f));
                    continue;
                }
            }
            out.add(curr);
        }
        return out;
    }

    private static List<RowPart> assembleRowParts(List<PlacedGlyph> glyphs) {
        List<RowPart> parts = new ArrayList<>();
        TextBuilder activeText = null;
        PlacedGlyph prev = null;

        for (PlacedGlyph curr : glyphs) {
            float gap = prev == null ? 0.0f : curr.xGui - (prev.xGui + prev.wGui);

            if (curr.kind == GlyphKind.ASCII) {
                boolean columnBreak = prev != null && gap >= COLUMN_GAP_PX;
                boolean wordSpace = prev != null && !columnBreak
                        && (gap >= WORD_SPACE_GAP_PX || (curr.spaceBefore && gap >= EXPLICIT_SPACE_GAP_PX));

                if (activeText != null && prev != null && prev.kind == GlyphKind.ASCII && !columnBreak
                        && activeText.canAppend(curr, wordSpace)) {
                    if (wordSpace) {
                        activeText.appendSpace();
                    }
                    activeText.append(curr);
                } else {
                    if (activeText != null) {
                        parts.add(activeText.build());
                        activeText = null;
                    }
                    if (prev != null) {
                        addSeparatorGap(parts, prev.kind, GlyphKind.ASCII, gap, curr.spaceBefore);
                    }
                    activeText = new TextBuilder(curr);
                }
            } else {
                if (activeText != null) {
                    parts.add(activeText.build());
                    activeText = null;
                }
                if (prev != null) {
                    addSeparatorGap(parts, prev.kind, curr.kind, gap, curr.spaceBefore);
                }
                if (curr.kind == GlyphKind.ICON) {
                    parts.add(new IconPart(curr.cp, curr.iconFont, curr.color, curr.wGui, curr.iconLocalY));
                } else {
                    Style st = Style.EMPTY
                            .withFont(DEFAULT_FONT)
                            .withBold(curr.bold)
                            .withItalic(curr.italic)
                            .withUnderlined(curr.underlined)
                            .withStrikethrough(curr.strikethrough)
                            .withObfuscated(curr.obfuscated);
                    if (curr.color != null) {
                        st = st.withColor(curr.color);
                    }
                    parts.add(new SymbolPart(new String(Character.toChars(curr.cp)), st));
                }
            }
            prev = curr;
        }
        if (activeText != null) {
            parts.add(activeText.build());
        }
        return parts;
    }

    private static void addSeparatorGap(List<RowPart> parts, GlyphKind prevKind, GlyphKind currKind,
                                        float gap, boolean explicitSpace) {
        if (prevKind == GlyphKind.ASCII && currKind == GlyphKind.ASCII) {
            if (gap >= COLUMN_GAP_PX) {
                parts.add(new GapPart(Math.min(MAX_EXPLICIT_GAP_PX, Math.round(gap))));
            } else if (gap >= WORD_SPACE_GAP_PX || (explicitSpace && gap >= EXPLICIT_SPACE_GAP_PX)) {
                parts.add(new GapPart(Math.max(3, Math.round(gap))));
            }
            return;
        }
        if (prevKind == GlyphKind.ICON && currKind == GlyphKind.ICON && gap <= -0.5f) {
            parts.add(new GapPart(Math.max(-MAX_EXPLICIT_GAP_PX, Math.round(gap))));
            return;
        }
        int rounded = Math.round(gap);
        if (rounded > 0) {
            parts.add(new GapPart(Math.min(MAX_EXPLICIT_GAP_PX, rounded)));
        }
    }

    private static boolean isInvisibleSpace(FontDescription font, int cp, GlyphMetrics metrics) {
        if (cp == ' ' || cp == '\u00A0' || cp == ZERO_WIDTH_NON_JOINER
                || (cp >= SPACE_GLYPH_MIN && cp <= SPACE_GLYPH_MAX)) {
            return true;
        }
        return metrics.isEmpty(font, cp);
    }

    private static int decodeStruck(int cp) {
        if (cp <= STRUCK_MIN + 9) {
            return '0' + (cp - STRUCK_MIN);
        }
        return cp == STRUCK_MIN + 10 ? ',' : '.';
    }

    private static boolean isAsciiSheetSymbol(int cp) {
        if (cp >= 0x2500 && cp <= 0x259F) {
            return true;
        }
        return switch (cp) {
            case 0x00A3, 0x0192, 0x00AA, 0x00BA, 0x00AC, 0x00AB, 0x00BB,
                    0x2205, 0x2208, 0x2261, 0x00B1, 0x2265, 0x2264,
                    0x2320, 0x2321, 0x00F7, 0x2248, 0x00B0, 0x2219,
                    0x221A, 0x207F, 0x00B2, 0x25A0 -> true;
            default -> false;
        };
    }

    private static boolean sameColor(TextColor a, TextColor b) {
        if (a == b) {
            return true;
        }
        return a != null && b != null && a.getValue() == b.getValue();
    }

    private static int rgbOf(TextColor c) {
        return c == null ? 0xFFFFFF : c.getValue();
    }

    private static int colorDistance(TextColor a, TextColor b) {
        int c0 = rgbOf(a);
        int c1 = rgbOf(b);
        return Math.abs(((c0 >> 16) & 0xFF) - ((c1 >> 16) & 0xFF))
                + Math.abs(((c0 >> 8) & 0xFF) - ((c1 >> 8) & 0xFF))
                + Math.abs((c0 & 0xFF) - (c1 & 0xFF));
    }

    private static final class TextBuilder {
        private final StringBuilder sb = new StringBuilder();
        private final List<Integer> colors = new ArrayList<>();
        private final boolean bold;
        private final boolean italic;
        private final boolean underlined;
        private final boolean strikethrough;
        private final boolean obfuscated;
        private final TextColor firstColor;
        private TextColor lastColor;
        private int lastCp;
        private boolean multiColor;

        private TextBuilder(PlacedGlyph first) {
            this.bold = first.bold;
            this.italic = first.italic;
            this.underlined = first.underlined;
            this.strikethrough = first.strikethrough;
            this.obfuscated = first.obfuscated;
            this.firstColor = first.color;
            this.lastColor = first.color;
            append(first);
        }

        private boolean canAppend(PlacedGlyph next, boolean hadSpace) {
            if (next.bold != bold || next.italic != italic
                    || next.underlined != underlined
                    || next.strikethrough != strikethrough
                    || next.obfuscated != obfuscated) {
                return false;
            }
            if (sameColor(lastColor, next.color)) {
                return true;
            }
            if (obfuscated) {
                return false;
            }
            // 同一个单词内部变色（逐字渐变/彩虹字）合并；避免把 "HP"(红)+":100"(白) 误判成渐变。
            // 跨空格变色时，仅当原本已是渐变或前段只有 1~2 个字符且色差平滑时才继续合并，
            // 避免把 "Owner: "（灰）和 "Steve"（白）或 "Click "（金）和 "to buy"（灰）粘在一起。
            if (!hadSpace) {
                return (Character.isLetter(lastCp) && Character.isLetter(next.cp))
                        || colorDistance(lastColor, next.color) <= GRADIENT_COLOR_DIST;
            }
            return colorDistance(lastColor, next.color) <= GRADIENT_COLOR_DIST
                    && (multiColor || colors.size() <= 2);
        }

        private void appendSpace() {
            sb.append(' ');
            lastCp = ' ';
        }

        private void append(PlacedGlyph g) {
            sb.appendCodePoint(g.cp);
            if (!sameColor(firstColor, g.color)) {
                multiColor = true;
            }
            lastColor = g.color;
            lastCp = g.cp;
            colors.add(rgbOf(g.color));
        }

        private TextPart build() {
            int[] gradient = null;
            if (multiColor && colors.size() >= 2) {
                gradient = new int[colors.size()];
                for (int i = 0; i < colors.size(); i++) {
                    gradient[i] = colors.get(i);
                }
            }
            return new TextPart(sb.toString(), firstColor, gradient,
                    bold, italic, underlined, strikethrough, obfuscated);
        }
    }

    // ---- 数据模型 ----

    enum GlyphKind {
        ASCII,
        SYMBOL,
        ICON
    }

    record FontLine(int lineIndex, boolean offset, boolean blockTooltip, FontDescription baseFont) {
    }

    private record PlacedGlyph(
            int order,
            int cp,
            GlyphKind kind,
            float xGui,
            float wGui,
            TextColor color,
            boolean bold,
            boolean italic,
            boolean underlined,
            boolean strikethrough,
            boolean obfuscated,
            boolean spaceBefore,
            FontDescription iconFont,
            int iconLocalY) {
        private PlacedGlyph withBold(float newWidth) {
            return new PlacedGlyph(order, cp, kind, xGui, newWidth, color,
                    true, italic, underlined, strikethrough, obfuscated,
                    spaceBefore, iconFont, iconLocalY);
        }
    }

    sealed interface RowPart permits TextPart, SymbolPart, IconPart, GapPart {
    }

    record TextPart(
            String text,
            TextColor color,
            int[] gradientRgb,
            boolean bold,
            boolean italic,
            boolean underlined,
            boolean strikethrough,
            boolean obfuscated) implements RowPart {
    }

    /** 供详细来源探针使用：一行里所有可见文字（图标/间距除外）。 */
    private static String plainRow(ParsedRow row) {
        if (row == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (RowPart part : row.parts) {
            if (part instanceof TextPart text) {
                out.append(text.text);
            } else if (part instanceof SymbolPart symbol) {
                out.append(symbol.text);
            }
        }
        return out.toString();
    }

    record SymbolPart(String text, Style style) implements RowPart {
    }

    record IconPart(
            int codePoint,
            FontDescription font,
            TextColor color,
            float widthGuiPx,
            int localY) implements RowPart {
    }

    record GapPart(int pixels) implements RowPart {
    }

    record ParsedRow(List<RowPart> parts, boolean centered, int leftIndentPx) {
    }

    record ParsedTooltip(Map<Integer, ParsedRow> rows, int totalRows, boolean hasBackground) {
    }

    private sealed interface RenderOp permits TextOp, IconOp, GapOp {
    }

    private record TextOp(Component component, int width) implements RenderOp {
    }

    private record IconOp(Component component, int width, int localY) implements RenderOp {
    }

    private record GapOp(int pixels) implements RenderOp {
    }

    private record ResolvedRow(int lineIndex, List<RenderOp> ops, int width, boolean centered, int indentPx) {
    }

    interface GlyphMetrics {
        float rawAdvance(FontDescription font, int codePoint, boolean bold);

        boolean isEmpty(FontDescription font, int codePoint);

        float defaultAdvance(int codePoint, boolean bold);

        float iconWidthGuiPx(FontDescription nonOffsetFont, int codePoint);

        int iconLocalY(FontDescription nonOffsetFont, int lineIndex);
    }

    private static final class LiveGlyphMetrics implements GlyphMetrics {
        private final Font.Provider provider;
        private final GlyphSource defaultSource;
        private final Map<FontDescription, GlyphSource> sources = new HashMap<>();
        private final Map<FontDescription, Integer> localYCache = new HashMap<>();

        private LiveGlyphMetrics(Font.Provider provider) {
            this.provider = provider;
            this.defaultSource = provider.glyphs(DEFAULT_FONT);
        }

        private GlyphSource source(FontDescription font) {
            FontDescription key = font == null ? DEFAULT_FONT : font;
            return sources.computeIfAbsent(key, provider::glyphs);
        }

        @Override
        public float rawAdvance(FontDescription font, int codePoint, boolean bold) {
            GlyphSource src = source(font);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            return glyph == null ? 0.0f : glyph.info().getAdvance(bold);
        }

        @Override
        public boolean isEmpty(FontDescription font, int codePoint) {
            GlyphSource src = source(font);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            if (glyph == null) {
                return true;
            }
            if (glyph.info() == SpecialGlyphs.MISSING) {
                return false;
            }
            return glyph.createGlyph(0.0f, 0.0f, -1, 0, Style.EMPTY, 0.0f, 0.0f) == null;
        }

        @Override
        public float defaultAdvance(int codePoint, boolean bold) {
            BakedGlyph glyph = defaultSource == null ? null : defaultSource.getGlyph(codePoint);
            if (glyph == null || glyph.info() == SpecialGlyphs.MISSING) {
                return 6.0f;
            }
            return glyph.info().getAdvance(bold);
        }

        @Override
        public float iconWidthGuiPx(FontDescription nonOffsetFont, int codePoint) {
            GlyphSource src = source(nonOffsetFont);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            if (glyph == null) {
                return 0.0f;
            }
            TextRenderable.Styled rendered = glyph.createGlyph(0.0f, 0.0f, -1, 0, Style.EMPTY, 0.0f, 0.0f);
            if (rendered != null) {
                float w = (rendered.right() - rendered.left()) * 2.0f;
                if (w > 0.0f) {
                    return w;
                }
            }
            return Math.max(0.0f, (glyph.info().getAdvance(false) - 1.0f) * 2.0f);
        }

        @Override
        public int iconLocalY(FontDescription nonOffsetFont, int lineIndex) {
            Integer cached = localYCache.get(nonOffsetFont);
            if (cached != null) {
                return cached;
            }
            int fallback = -3 - (lineIndex - 1) * 5;
            GlyphSource src = source(nonOffsetFont);
            BakedGlyph anchor = src == null ? null : src.getGlyph('A');
            if (anchor != null && anchor.info() != SpecialGlyphs.MISSING) {
                TextRenderable.Styled rendered = anchor.createGlyph(0.0f, 0.0f, -1, 0, Style.EMPTY, 0.0f, 0.0f);
                if (rendered != null) {
                    fallback = Math.round(-rendered.top());
                }
            }
            localYCache.put(nonOffsetFont, fallback);
            return fallback;
        }
    }
}
