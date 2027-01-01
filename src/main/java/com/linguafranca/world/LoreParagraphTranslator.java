package com.linguafranca.world;

import com.linguafranca.TextTranslator;
import com.linguafranca.core.Normalizer;
import com.linguafranca.core.TranslationContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/**
 * 物品说明（Lore）跨行整句合并翻译与自动重排引擎（全服通用核心技术）：
 * <ul>
 *   <li>MC 服务器普遍将物品说明按 ~26~32 字符强行断行（如 {@code Apply this skin to any} / {@code tool at a Smithing Table}，
 *       或跨色断行 {@code Discover all the biomes in} / {@code §bThe Aether}、{@code Redeem this cosmetic at} / {@code §eCosmo's Cosmetics}），
 *       逐行孤立翻译必出语序崩坏与残句；</li>
 *   <li>本模块在 {@code TextTranslator.guardList} 与容器预取阶段识别无图标的连续断行段落（支持行内多色高亮与跨行衔接高亮词），
 *       先合并为完整英文句子交由术语锁词 + LLM/免费模型一次翻译，再把原行内高亮色精准投影回译文并按中文视觉宽度均衡折行；</li>
 *   <li>整段在途翻译期间短时抑制碎片行入队，避免把半截英文送去机翻污染缓存。</li>
 * </ul>
 */
public final class LoreParagraphTranslator {
    private static final long PENDING_SUPPRESS_TTL_MS = 4_500L;
    private static final int MIN_TARGET_CJK_PER_LINE = 10;
    /** 严格控制在 MC 26.4 Tooltip.MAX_WIDTH=170px 以内（16*9=144px，加粗 160px < 170px），杜绝二次折行出 1 字孤尾。 */
    private static final int MAX_TARGET_CJK_PER_LINE = 16;

    private static final Pattern COLON_LABEL_LINE = Pattern.compile("^[A-Za-z][A-Za-z0-9 '&/-]{1,22}:\\s*.*$");
    private static final Pattern ACTION_OR_BULLET_LINE = Pattern.compile(
            "(?i)^(?:[-*+•·▪▸►\\[\\(]|(?:left|right|shift|middle)[ -]?click\\b|click\\s+to\\b|press\\s+|hold\\s+)");
    private static final Pattern SENTENCE_END_PUNCT = Pattern.compile("[.!?:;\\)\\]\\u3002\\uff01\\uff1f\\uff1a\\uff1b]$");
    private static final Pattern LEADING_ARTICLE = Pattern.compile("(?i)^(?:the|a|an)\\s+");
    private static final Pattern WORD_SPLIT = Pattern.compile("\\s+");
    private static final Pattern LOWERCASE_FINAL_WORD = Pattern.compile(".*[a-z]{2,}$");
    /** 行尾悬空语法连接词/介词/动名词：下一行即便换了高亮色或大写专名（如 §bThe Aether / §cTaking Damage）也必定是本句延续。 */
    private static final Pattern DANGLING_CONNECTOR_END = Pattern.compile(
            "(?i)(?:^|\\s)(?:of|at|in|to|for|the|a|an|any|your|my|our|their|his|her|its|this|that|with|from|by|into|onto|on|as|and|or"
                    + "|within|without|under|over|above|below|between|through|across|around|about|after|before|during|until|while|when|where|than|near|against|towards|toward|upon|per|every|each|all|both|some|more|less|other|another"
                    + "|using|wearing|holding|taking|dealing|having|getting|killing|slaying|defeating|mining|fishing|catching|collecting|reaching|spending|earning|visiting|completing|crafting|placing|breaking|opening|buying|selling|trading|feeding|breeding|taming|riding|surviving|finding|discovering|exploring|unlocking|claiming|winning|be|being|not|no|never|only|just)$");
    /** 行尾悬空数字/百分比（如 "Defeat the Marauder within 90" + "seconds"、"Collect 50" + "§bDiamonds"、"Grants +15%" + "§aSpeed"）。 */
    private static final Pattern DANGLING_NUMBER_END = Pattern.compile("(?:^|\\s)[+-]?\\d+(?:[.,]\\d+)?%?$");

    /** 正在进行整段翻译的碎片行短时抑制表（归一化原文 -> 过期时间戳），防止 TooltipTextMixin 重复把半句话送去机翻。 */
    private static final ConcurrentHashMap<String, Long> PENDING_FRAGMENT_LINES = new ConcurrentHashMap<>();

    private LoreParagraphTranslator() {
    }

    public static final class StyledSpan {
        public final String text;
        public final Style style;

        public StyledSpan(String text, Style style) {
            this.text = text;
            this.style = style == null ? Style.EMPTY : style;
        }
    }

    public static final class ParagraphRun {
        public final int start;
        public final int end; // inclusive
        public final String mergedText;
        public final List<String> rawLines;
        public final Style baseStyle;
        public final List<StyledSpan> spans;

        public ParagraphRun(int start, int end, String mergedText, List<String> rawLines,
                     Style baseStyle, List<StyledSpan> spans) {
            this.start = start;
            this.end = end;
            this.mergedText = mergedText;
            this.rawLines = rawLines;
            this.baseStyle = baseStyle == null ? Style.EMPTY : baseStyle;
            this.spans = spans == null ? List.of() : spans;
        }

        public int lineCount() {
            return end - start + 1;
        }
    }

    private record LineMeta(
            String plain,
            Style baseStyle,
            Integer rgb,
            boolean italic,
            List<StyledSpan> spans,
            boolean eligible,
            boolean continuationOnly,
            boolean startsNewRunOnly
    ) {
    }

    /** 扫描 tooltip 行列表（跳过第 0 行物品标题），识别所有连续跨行英文段落（支持行内与跨行高亮色）。 */
    static List<ParagraphRun> findWrappedParagraphs(List<Component> lines) {
        if (lines == null || lines.size() < 3) {
            return List.of();
        }
        int n = lines.size();
        LineMeta[] metas = new LineMeta[n];
        for (int i = 1; i < n; i++) {
            metas[i] = inspectLine(lines.get(i));
        }

        List<ParagraphRun> runs = new ArrayList<>();
        int i = 1;
        while (i < n) {
            if (!metas[i].eligible()) {
                i++;
                continue;
            }
            int start = i;
            int end = i;
            while (end + 1 < n
                    && (metas[end + 1].eligible() || metas[end + 1].continuationOnly())
                    && shouldJoin(metas[end], metas[end + 1])) {
                end++;
            }
            if (end > start) {
                StringBuilder joined = new StringBuilder();
                List<String> raws = new ArrayList<>(end - start + 1);
                List<StyledSpan> allSpans = new ArrayList<>();
                for (int k = start; k <= end; k++) {
                    String t = metas[k].plain();
                    raws.add(t);
                    if (joined.length() > 0) {
                        joined.append(' ');
                    }
                    joined.append(t);
                    allSpans.addAll(metas[k].spans());
                }
                Style dominant = dominantSpanStyle(allSpans, metas[start].baseStyle());
                runs.add(new ParagraphRun(start, end, joined.toString(), raws, dominant, allSpans));
                i = end + 1;
            } else {
                i++;
            }
        }
        return runs;
    }

    /** 在 tooltip 渲染前把整段已命中译文的跨行 Lore 直接替换成顺畅的中文重排行（保留行内高亮色）；未命中时整段入队并短时抑制碎片行。 */
    public static List<Component> rewriteTooltipParagraphs(List<Component> lines) {
        return rewriteTooltipParagraphsWithOutcome(lines).value();
    }

    public static TranslationContext.Outcome<List<Component>> rewriteTooltipParagraphsWithOutcome(List<Component> lines) {
        return rewriteTooltipParagraphsWithOutcome(
                lines,
                text -> TextTranslator.translateTooltipSegment(text, java.util.Set.of()),
                TextTranslator::lookupLocalOnly);
    }

    public static List<Component> rewriteTooltipParagraphs(
            List<Component> lines,
            Function<String, String> translator
    ) {
        return rewriteTooltipParagraphsWithOutcome(lines, translator, TextTranslator::lookupLocalOnly).value();
    }

    public static List<Component> rewriteTooltipParagraphs(
            List<Component> lines,
            Function<String, String> translator,
            Function<String, String> localLookup
    ) {
        return rewriteTooltipParagraphsWithOutcome(lines, translator, localLookup).value();
    }

    public static TranslationContext.Outcome<List<Component>> rewriteTooltipParagraphsWithOutcome(
            List<Component> lines,
            Function<String, String> translator,
            Function<String, String> localLookup
    ) {
        List<ParagraphRun> runs = findWrappedParagraphs(lines);
        if (runs.isEmpty()) {
            return TranslationContext.Outcome.ready(lines);
        }
        List<Component> out = null;
        boolean anyPending = false;
        long now = System.currentTimeMillis();
        for (int ri = runs.size() - 1; ri >= 0; ri--) {
            ParagraphRun run = runs.get(ri);
            String zh = translator.apply(run.mergedText);
            if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(run.mergedText) || !Normalizer.hasCjk(zh)) {
                anyPending = true;
                if (PENDING_FRAGMENT_LINES.size() > 512) {
                    PENDING_FRAGMENT_LINES.entrySet().removeIf(e -> now > e.getValue());
                }
                if (PENDING_FRAGMENT_LINES.size() > 1024) PENDING_FRAGMENT_LINES.clear();
                long until = now + PENDING_SUPPRESS_TTL_MS;
                for (String rawLine : run.rawLines) {
                    String key = Normalizer.cacheKey(rawLine);
                    if (!key.isEmpty()) {
                        PENDING_FRAGMENT_LINES.put(key, until);
                    }
                }
                continue;
            }
            for (String rawLine : run.rawLines) {
                PENDING_FRAGMENT_LINES.remove(Normalizer.cacheKey(rawLine));
            }
            String cleanZh = zh.trim();
            Style[] perChar = projectHighlightStyles(cleanZh, run.baseStyle, run.spans, localLookup);
            List<int[]> slices = wrapChineseRanges(cleanZh, run.lineCount());
            if (out == null) {
                out = new ArrayList<>(lines);
            }
            List<Component> repl = new ArrayList<>(slices.size());
            for (int[] range : slices) {
                repl.add(buildStyledSlice(cleanZh, perChar, range[0], range[1], TextTranslator.cjkStyle(run.baseStyle)));
            }
            out.subList(run.start, run.end + 1).clear();
            out.addAll(run.start, repl);
        }
        return TranslationContext.Outcome.of(out == null ? lines : out, anyPending);
    }

    /** 容器预取：跨行段落按整句加入预取批，单行按冒号标签切分与渲染键对齐，避免预取半截句或无效整行。 */
    public static void collectPrefetchCandidates(
            List<Component> tooltipLines,
            boolean skipTitle,
            java.util.function.Consumer<String> candidateSink
    ) {
        if (tooltipLines == null || tooltipLines.isEmpty()) {
            return;
        }
        List<ParagraphRun> runs = findWrappedParagraphs(tooltipLines);
        boolean[] covered = new boolean[tooltipLines.size()];
        for (ParagraphRun run : runs) {
            candidateSink.accept(run.mergedText);
            for (int k = run.start; k <= run.end; k++) {
                covered[k] = true;
            }
        }
        for (int li = 0; li < tooltipLines.size(); li++) {
            if ((li == 0 && skipTitle) || covered[li]) {
                continue;
            }
            Component line = tooltipLines.get(li);
            if (line == null) {
                continue;
            }
            emitSingleLinePrefetch(line, candidateSink);
        }
    }

    /** 单行预取：若行首为独立的冒号标签子节点（如 "Time Left: " + "10 hours 51 minutes"），拆成标签与值分别预取，与渲染查表键 100% 对齐。 */
    private static void emitSingleLinePrefetch(Component line, java.util.function.Consumer<String> sink) {
        List<StyledSpan> spans = new ArrayList<>();
        boolean[] hasNonText = {false};
        line.visit((style, part) -> {
            if (part == null || part.isEmpty()) {
                return Optional.empty();
            }
            String clean = part.indexOf('\u00a7') >= 0 ? ChatFormatting.stripFormatting(part) : part;
            if (clean == null || clean.isEmpty()) {
                return Optional.empty();
            }
            for (int i = 0; i < clean.length(); i++) {
                if (isPrivateGlyph(clean.charAt(i))) {
                    hasNonText[0] = true;
                    break;
                }
            }
            spans.add(new StyledSpan(clean, style));
            return Optional.empty();
        }, Style.EMPTY);
        if (spans.size() >= 2 && !hasNonText[0]) {
            String first = spans.get(0).text.trim();
            if (first.endsWith(":") && first.length() >= 3 && first.length() <= 24) {
                sink.accept(first);
                StringBuilder rest = new StringBuilder();
                for (int i = 1; i < spans.size(); i++) {
                    rest.append(spans.get(i).text);
                }
                String tail = rest.toString().trim();
                if (!tail.isEmpty()) {
                    java.util.Set<String> lineProtect = com.linguafranca.NameGuard.protectedTokens(line.getString());
                    if (!lineProtect.contains(tail)) {
                        if (!lineProtect.isEmpty()) {
                            com.linguafranca.NameGuard.Masked maskedTail =
                                    com.linguafranca.NameGuard.mask(tail);
                            if (!com.linguafranca.NameGuard.isOnlyPlaceholders(maskedTail.text())) {
                                sink.accept(maskedTail.text());
                            }
                        } else {
                            sink.accept(tail);
                        }
                    }
                }
                return;
            }
        }
        sink.accept(line.getString());
    }

    /** 判断某单行是否属于正在等待整段翻译的碎片行（由 TooltipTextMixin / TextTranslator 调用以防半句污染）。 */
    public static boolean isPendingParagraphLine(String rawLine) {
        if (rawLine == null || rawLine.isBlank() || PENDING_FRAGMENT_LINES.isEmpty()) {
            return false;
        }
        String key = Normalizer.cacheKey(rawLine);
        Long until = PENDING_FRAGMENT_LINES.get(key);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() > until) {
            PENDING_FRAGMENT_LINES.remove(key, until);
            return false;
        }
        return true;
    }

    /** 将原文段落里的彩色/加粗高亮词投影回中文译文（精确匹配 → 本地词典查译 → 数字匹配）。 */
    public static Style[] projectHighlightStyles(
            String zh,
            Style baseStyle,
            List<StyledSpan> spans,
            Function<String, String> localLookup
    ) {
        int n = zh.length();
        Style baseCjk = TextTranslator.cjkStyle(baseStyle);
        Style[] perChar = new Style[n];
        Arrays.fill(perChar, baseCjk);
        if (spans == null || spans.size() <= 1 || n == 0) {
            return perChar;
        }
        boolean[] claimed = new boolean[n];
        String zhLower = zh.toLowerCase(Locale.ROOT);
        int searchFrom = 0;

        // 合并相邻同样式高亮段，避免逐词切碎导致查词典漏命中
        List<StyledSpan> merged = mergeAdjacentSameStyle(spans);
        for (StyledSpan sp : merged) {
            if (sameVisualStyle(sp.style, baseStyle)) {
                continue;
            }
            String tok = sp.text.trim();
            if (tok.isEmpty()) {
                continue;
            }
            Style hi = TextTranslator.cjkStyle(sp.style);
            int[] hit = findHighlightMatch(zh, zhLower, tok, claimed, searchFrom, localLookup);
            if (hit != null) {
                for (int k = hit[0]; k < hit[1] && k < n; k++) {
                    perChar[k] = hi;
                    claimed[k] = true;
                }
                if (hit[0] >= searchFrom) {
                    searchFrom = hit[1];
                }
            }
        }
        return perChar;
    }

    private static List<StyledSpan> mergeAdjacentSameStyle(List<StyledSpan> spans) {
        List<StyledSpan> out = new ArrayList<>(spans.size());
        for (StyledSpan sp : spans) {
            if (!out.isEmpty() && sameVisualStyle(out.get(out.size() - 1).style, sp.style)) {
                StyledSpan prev = out.get(out.size() - 1);
                String sep = (!prev.text.endsWith(" ") && !sp.text.startsWith(" ")) ? " " : "";
                out.set(out.size() - 1, new StyledSpan(prev.text + sep + sp.text, prev.style));
            } else {
                out.add(sp);
            }
        }
        return out;
    }

    private static int[] findHighlightMatch(
            String zh, String zhLower, String rawTok, boolean[] claimed,
            int searchFrom, Function<String, String> localLookup) {
        // 1. 精确/忽略大小写匹配（数字、+50%、玩家名、/命令、Cosmo 等）
        int[] exact = findUnclaimed(zh, zhLower, rawTok, claimed, searchFrom, true);
        if (exact != null) {
            return exact;
        }
        // 2. 本地词表/缓存查译（0ms，不发网络请求）
        if (localLookup != null && Normalizer.hasLatinLetter(rawTok)) {
            String tokZh = localLookup.apply(rawTok);
            if (tokZh != null && !tokZh.isBlank()) {
                int[] hit = findUnclaimed(zh, zhLower, tokZh.trim(), claimed, searchFrom, false);
                if (hit != null) {
                    return hit;
                }
            }
            // 去前导冠词再查一次（如 "The Aether" → "Aether" → "天境"）
            String stripped = LEADING_ARTICLE.matcher(rawTok).replaceFirst("").trim();
            if (!stripped.equals(rawTok) && stripped.length() >= 3) {
                String tokZh2 = localLookup.apply(stripped);
                if (tokZh2 != null && !tokZh2.isBlank()) {
                    int[] hit = findUnclaimed(zh, zhLower, tokZh2.trim(), claimed, searchFrom, false);
                    if (hit != null) {
                        return hit;
                    }
                }
            }
        }
        return null;
    }

    private static int[] findUnclaimed(
            String zh, String zhLower, String needle, boolean[] claimed, int from, boolean ignoreCase) {
        if (needle == null || needle.isEmpty() || needle.length() > zh.length()) {
            return null;
        }
        String hay = ignoreCase ? zhLower : zh;
        String ndl = ignoreCase ? needle.toLowerCase(Locale.ROOT) : needle;
        int idx = hay.indexOf(ndl, Math.max(0, from));
        while (idx >= 0) {
            if (!anyClaimed(claimed, idx, idx + ndl.length())) {
                return new int[]{idx, idx + ndl.length()};
            }
            idx = hay.indexOf(ndl, idx + 1);
        }
        if (from > 0) {
            idx = hay.indexOf(ndl);
            while (idx >= 0 && idx < from) {
                if (!anyClaimed(claimed, idx, idx + ndl.length())) {
                    return new int[]{idx, idx + ndl.length()};
                }
                idx = hay.indexOf(ndl, idx + 1);
            }
        }
        return null;
    }

    private static boolean anyClaimed(boolean[] claimed, int s, int e) {
        for (int i = s; i < e && i < claimed.length; i++) {
            if (claimed[i]) {
                return true;
            }
        }
        return false;
    }

    private static Component buildStyledSlice(String zh, Style[] perChar, int start, int end, Style fallback) {
        int s = start;
        int e = end;
        while (s < e && zh.charAt(s) == ' ') {
            s++;
        }
        while (e > s && zh.charAt(e - 1) == ' ') {
            e--;
        }
        if (s >= e) {
            return Component.literal("").setStyle(fallback);
        }
        boolean uniform = true;
        Style first = perChar[s];
        for (int i = s + 1; i < e; i++) {
            if (!perChar[i].equals(first)) {
                uniform = false;
                break;
            }
        }
        if (uniform) {
            return Component.literal(zh.substring(s, e)).setStyle(first);
        }
        MutableComponent out = Component.empty();
        int i = s;
        while (i < e) {
            Style st = perChar[i];
            int j = i + 1;
            while (j < e && perChar[j].equals(st)) {
                j++;
            }
            out.append(Component.literal(zh.substring(i, j)).setStyle(st));
            i = j;
        }
        return out;
    }

    /**
     * 按视觉宽度把整句中文均衡折成紧凑的提示框行（优先在标点/空格后断开，不留下 1~2 字孤尾）。
     */
    static List<String> wrapChineseLines(String zh, int origLineCount) {
        if (zh == null || zh.isBlank()) {
            return List.of();
        }
        String clean = zh.trim();
        List<int[]> ranges = wrapChineseRanges(clean, origLineCount);
        List<String> out = new ArrayList<>(ranges.size());
        for (int[] r : ranges) {
            String piece = clean.substring(r[0], r[1]).trim();
            if (!piece.isEmpty()) {
                out.add(piece);
            }
        }
        return out;
    }

    private static List<int[]> wrapChineseRanges(String clean, int origLineCount) {
        if (clean == null || clean.isEmpty()) {
            return List.of();
        }
        float totalW = visualWidthUnits(clean);
        if (origLineCount <= 1 || totalW <= MAX_TARGET_CJK_PER_LINE) {
            return List.of(new int[]{0, clean.length()});
        }
        int targetLines = Math.max(2, Math.min(origLineCount, (int) Math.ceil(totalW / MAX_TARGET_CJK_PER_LINE)));
        if (totalW > 14.0f && targetLines == 1) {
            targetLines = 2;
        }
        float targetW = Math.max(MIN_TARGET_CJK_PER_LINE, totalW / targetLines);
        if (targetLines == 2 && totalW <= 22.0f) {
            targetW = totalW / 2.0f;
        }

        List<int[]> result = new ArrayList<>(targetLines + 1);
        int start = 0;
        int len = clean.length();
        while (start < len) {
            float remW = visualWidthUnits(clean.substring(start));
            if (remW <= targetW + 2.5f || result.size() >= origLineCount + 1) {
                result.add(new int[]{start, len});
                break;
            }
            int splitIdx = findBestBreak(clean, start, targetW);
            if (splitIdx <= start || splitIdx >= len) {
                result.add(new int[]{start, len});
                break;
            }
            result.add(new int[]{start, splitIdx});
            start = splitIdx;
            while (start < len && clean.charAt(start) == ' ') {
                start++;
            }
        }
        if (result.size() >= 2) {
            int[] last = result.get(result.size() - 1);
            if (visualWidthUnits(clean.substring(last[0], last[1]).trim()) <= 2.5f) {
                result.remove(result.size() - 1);
                result.get(result.size() - 1)[1] = last[1];
            }
        }
        return result;
    }

    private static int findBestBreak(String s, int start, float targetW) {
        int len = s.length();
        float acc = 0.0f;
        int bestPos = -1;
        float bestScore = Float.MAX_VALUE;
        for (int i = start; i < len; i++) {
            char c = s.charAt(i);
            acc += charWidthUnit(c);
            if (acc < targetW * 0.55f) {
                continue;
            }
            if (acc > targetW * 1.35f && bestPos > start) {
                break;
            }
            int nextPos = i + 1;
            if (nextPos >= len) {
                break;
            }
            char nextC = s.charAt(nextPos);
            if (isAsciiAlnum(c) && isAsciiAlnum(nextC)) {
                continue;
            }
            if (isClosingPunct(nextC)) {
                continue;
            }
            float dist = Math.abs(acc - targetW);
            float bonus = isGoodBreakAfter(c) ? -2.2f : (c == ' ' ? -1.4f : 0.0f);
            float score = dist + bonus;
            if (score < bestScore) {
                bestScore = score;
                bestPos = nextPos;
            }
        }
        if (bestPos > start) {
            return bestPos;
        }
        acc = 0.0f;
        for (int i = start; i < len - 1; i++) {
            acc += charWidthUnit(s.charAt(i));
            if (acc >= targetW) {
                return i + 1;
            }
        }
        return len;
    }

    private static float visualWidthUnits(String s) {
        float w = 0.0f;
        for (int i = 0; i < s.length(); i++) {
            w += charWidthUnit(s.charAt(i));
        }
        return w;
    }

    private static float charWidthUnit(char c) {
        if (c >= 0x4E00 && c <= 0x9FFF) {
            return 1.0f;
        }
        if (c == ' ') {
            return 0.35f;
        }
        return c < 0x80 ? 0.55f : 0.9f;
    }

    private static boolean isGoodBreakAfter(char c) {
        return c == '\uff0c' || c == '\u3002' || c == '\uff1b' || c == '\uff01'
                || c == '\uff1f' || c == '\u3001' || c == ',' || c == ';' || c == '!' || c == '?';
    }

    private static boolean isClosingPunct(char c) {
        return c == '\uff0c' || c == '\u3002' || c == '\uff1b' || c == '\uff01'
                || c == '\uff1f' || c == '\u3001' || c == '\uff09' || c == '\u300b' || c == '\u3011'
                || c == ',' || c == '.' || c == ';' || c == '!' || c == '?' || c == ')' || c == ']';
    }

    private static boolean isAsciiAlnum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    private static boolean shouldJoin(LineMeta prev, LineMeta cur) {
        if (cur.startsNewRunOnly() || prev.italic() != cur.italic()) {
            return false;
        }
        String p = prev.plain();
        String c = cur.plain();
        if (p.isEmpty() || c.isEmpty() || SENTENCE_END_PUNCT.matcher(p).find()) {
            return false;
        }
        boolean sameColor = Objects.equals(prev.rgb(), cur.rgb());
        char firstC = c.charAt(0);
        if (firstC >= 'a' && firstC <= 'z') {
            return true;
        }
        if (DANGLING_NUMBER_END.matcher(p).find()) {
            return true;
        }
        if (prev.startsNewRunOnly()) {
            return DANGLING_CONNECTOR_END.matcher(p).find();
        }
        String[] words = WORD_SPLIT.split(p);
        if (words.length < 2) {
            return false;
        }
        if (sameColor) {
            return LOWERCASE_FINAL_WORD.matcher(words[words.length - 1]).matches()
                    || DANGLING_CONNECTOR_END.matcher(p).find();
        }
        // 跨色续行（如灰字 "Discover all the biomes in" + 青字 "The Aether"、"Defeat the Marauder without" + 红字 "Taking Damage"）
        return DANGLING_CONNECTOR_END.matcher(p).find();
    }

    private static Style dominantSpanStyle(List<StyledSpan> spans, Style fallback) {
        if (spans == null || spans.isEmpty()) {
            return fallback == null ? Style.EMPTY : fallback;
        }
        Map<Style, Integer> weights = new LinkedHashMap<>();
        Style best = fallback == null ? spans.get(0).style : fallback;
        int bestW = -1;
        for (StyledSpan sp : spans) {
            int w = sp.text.trim().length();
            if (w <= 0) {
                continue;
            }
            Style key = visualKey(sp.style);
            int total = weights.merge(key, w, Integer::sum);
            if (total > bestW) {
                bestW = total;
                best = sp.style;
            }
        }
        return best;
    }

    private static Style visualKey(Style st) {
        Style s = st == null ? Style.EMPTY : st;
        return Style.EMPTY
                .withColor(s.getColor())
                .withBold(s.isBold())
                .withItalic(s.isItalic())
                .withUnderlined(s.isUnderlined())
                .withStrikethrough(s.isStrikethrough())
                .withObfuscated(s.isObfuscated());
    }

    private static boolean sameVisualStyle(Style a, Style b) {
        Style sa = a == null ? Style.EMPTY : a;
        Style sb = b == null ? Style.EMPTY : b;
        return Objects.equals(sa.getColor(), sb.getColor())
                && sa.isBold() == sb.isBold()
                && sa.isItalic() == sb.isItalic()
                && sa.isUnderlined() == sb.isUnderlined()
                && sa.isStrikethrough() == sb.isStrikethrough()
                && sa.isObfuscated() == sb.isObfuscated();
    }

    private static LineMeta inspectLine(Component comp) {
        if (comp == null) {
            return new LineMeta("", Style.EMPTY, null, false, List.of(), false, false, false);
        }
        StringBuilder sb = new StringBuilder();
        List<StyledSpan> spans = new ArrayList<>();
        boolean[] unsafeFontOrGlyph = {false};

        comp.visit((style, part) -> {
            if (part == null || part.isEmpty()) {
                return Optional.empty();
            }
            Style st = style == null ? Style.EMPTY : style;
            if (st.getClickEvent() != null || st.getHoverEvent() != null || st.getInsertion() != null || !isDefaultFont(st)) {
                unsafeFontOrGlyph[0] = true;
                return Optional.of(Boolean.TRUE);
            }
            String cleanPart = part.indexOf('\u00a7') >= 0 ? ChatFormatting.stripFormatting(part) : part;
            if (cleanPart == null) {
                return Optional.empty();
            }
            for (int i = 0; i < cleanPart.length(); i++) {
                char ch = cleanPart.charAt(i);
                if (isPrivateGlyph(ch)) {
                    unsafeFontOrGlyph[0] = true;
                    return Optional.of(Boolean.TRUE);
                }
            }
            if (!cleanPart.isBlank()) {
                spans.add(new StyledSpan(cleanPart, st));
            }
            sb.append(cleanPart);
            return Optional.empty();
        }, Style.EMPTY);

        if (unsafeFontOrGlyph[0]) {
            return new LineMeta("", Style.EMPTY, null, false, List.of(), false, false, false);
        }
        String plain = WORD_SPLIT.matcher(sb.toString()).replaceAll(" ").trim();
        if (TextTranslator.isTooltipAuthor(plain) || TextTranslator.isSongTitle(plain)
                || com.orqol.lang.InputHints.keep(plain) || com.orqol.lang.OriginalLabels.keep(plain)
                || plain.length() < 2 || !Normalizer.hasLatinLetter(plain) || Normalizer.isMostlyCjk(plain)) {
            return new LineMeta(plain, Style.EMPTY, null, false, List.of(), false, false, false);
        }
        if (COLON_LABEL_LINE.matcher(plain).matches()
                || TextTranslator.looksLikeCommandOrUrl(plain)) {
            return new LineMeta(plain, Style.EMPTY, null, false, List.of(), false, false, false);
        }
        boolean startsNewRunOnly = ACTION_OR_BULLET_LINE.matcher(plain).find();
        Style dom = dominantSpanStyle(spans, comp.getStyle());
        Integer domRgb = dom.getColor() == null ? null : dom.getColor().getValue();
        boolean italic = dom.isItalic();
        // 项目符号/点击操作行（如 "- Right-Click with watering can to"）绝不可拼到上一行末尾，
        // 但允许作为新段落起点向下吸收被折行的后续半句（如 "water your crops"）。
        boolean eligible = plain.length() >= 4;
        boolean continuationOnly = !startsNewRunOnly && !eligible && plain.length() >= 2;
        return new LineMeta(plain, dom, domRgb, italic, spans, eligible, continuationOnly, startsNewRunOnly);
    }

    private static boolean isDefaultFont(Style style) {
        if (style == null) {
            return true;
        }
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

    private static boolean isPrivateGlyph(char c) {
        return (c >= 0xE000 && c <= 0xF8FF) || (c >= 0xA000 && c <= 0xD7FF)
                || Character.isSurrogate(c);
    }
}
