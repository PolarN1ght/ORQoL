package com.linguafranca.world;

import com.linguafranca.LinguaConfig;
import com.linguafranca.NameGuard;

import com.linguafranca.TextTranslator;
import com.linguafranca.core.Normalizer;
import com.linguafranca.core.TermFix;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/**
 * 书与笔 / 成书 / 讲台界面（{@code BookViewScreen} & {@code LecternScreen}）逐页正文翻译器：
 * <ul>
 *   <li>完整保留书页内的段落空行、颜色、加粗/斜体/下划线、自定义 PUA 图标、{@code ClickEvent}（如跳转页码/执行命令）与 {@code HoverEvent}；</li>
 *   <li>自动合并同一自然段内被硬换行的英文句子，作为一个完整语义段落送往高优先正式游戏车道（主 API 写 Tier 1，免费兜底写 Tier 2），
 *       避免逐行断句翻译腔；</li>
 *   <li>使用 {@link NameGuard#mask} 保护真实玩家名与 URL/命令，同时确保 Origin Realms NPC 名正常按起源风格翻译；</li>
 *   <li>翻页或打开书本时自动预热后续页面，后台译完后通过签名变化立即无缝重排中文（114px 标准书页宽，不闪屏、不截断）。</li>
 * </ul>
 */
public final class BookPageTranslator {
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile(
            "\\{\\{\\s*(\\d+)\\s*\\}\\}|\uff5b\uff5b\\s*(\\d+)\\s*\uff5d\uff5d");
    private static final Pattern ASCII_ELLIPSIS_AFTER_CJK = Pattern.compile("([\\u4E00-\\u9FFF])\\.{3}");
    private static final Pattern MULTI_WS_BOOK = Pattern.compile("\\s+");
    private static final Pattern BULLET_START = Pattern.compile("^(?:[\\-\u2022\u00b7\u25aa\u25b8\u25ba*+]\\s+|\\d+[.)]\\s+)");
    private static final Pattern CORRUPTED_SLASH_ZH = Pattern.compile(
            "(?:^|[\\s:\\uff1a\"'`(\\uff08\\[\\u3010])/[\\u4e00-\\u9fff]");

    public record ResolvedPage(Component component, String signature, boolean changed) {
    }

    private record Piece(String text, Style style, boolean atomic) {
    }

    private BookPageTranslator() {
    }

    public static boolean enabled() {
        LinguaConfig cfg = TextTranslator.configRef();
        return com.orqol.lang.Lang.translationOn() && cfg != null && cfg.enabled && !cfg.compatSafeMode
                && !com.orqol.lang.Lang.rawMode() && !TextTranslator.autoTranslationSuppressed();
    }

    /** 后台预热非当前页内容（仅触发异步排队，不阻塞当前帧）。 */
    public static void prefetchPage(Component rawPage) {
        if (rawPage == null || !enabled()) {
            return;
        }
        try {
            resolvePageWith(rawPage, TextTranslator::translateBookSegment);
        } catch (Throwable t) {
            com.linguafranca.core.LogOnce.warn("book.prefetch", "Book page prefetch failed", t);
        }
    }

    /** 翻译当前书页组件；未命中的段落会自动异步排队，已命中的段落立即以中文重排返回。 */
    public static ResolvedPage resolvePage(Component rawPage) {
        if (rawPage == null || !enabled()) {
            return null;
        }
        return resolvePageWith(rawPage, TextTranslator::translateBookSegment);
    }

    /** 包级可见，供离线单测直接注入翻译函数验收书页段落合并、样式/点击事件/PUA 保留。 */
    public static ResolvedPage resolvePageWith(Component rawPage, Function<String, String> translator) {
        if (rawPage == null || translator == null) {
            return null;
        }
        String whole = rawPage.getString();
        if (whole == null || whole.isBlank()
                || !Normalizer.hasLatinLetter(whole)
                || TextTranslator.hasSubstantialCjk(whole)) {
            return new ResolvedPage(rawPage, "raw", false);
        }
        List<List<Piece>> lines = splitIntoLines(rawPage);
        if (lines.isEmpty()) {
            return new ResolvedPage(rawPage, "raw", false);
        }

        List<List<Piece>> outLines = new ArrayList<>(lines.size());
        StringBuilder sig = new StringBuilder(64);
        boolean anyChanged = false;

        int i = 0;
        while (i < lines.size()) {
            List<Piece> line = lines.get(i);
            String plain = concatPlain(line).trim();
            if (plain.isEmpty() || !Normalizer.hasLatinLetter(plain) || Normalizer.isMostlyCjk(plain)) {
                outLines.add(line);
                sig.append('R').append(i).append(';');
                i++;
                continue;
            }
            // 若该行包含独立可点击链接/按钮片段（例如目录页每行带 ClickEvent.ChangePage），逐段独立翻译保留每个点击区
            if (hasAnyClickEvent(line)) {
                List<Piece> rebuilt = translateClickableLine(line, translator, sig);
                if (rebuilt != null) {
                    outLines.add(rebuilt);
                    anyChanged = true;
                } else {
                    outLines.add(line);
                    sig.append('P').append(i).append(';');
                }
                i++;
                continue;
            }
            // 合并同一自然段中被手动硬换行断开的连续英文行（避开空行、列表项、不同颜色/加粗标题）
            int end = i;
            while (end + 1 < lines.size() && canMergeHardWrappedLine(lines.get(end), lines.get(end + 1))) {
                end++;
            }
            List<Piece> merged = mergeLinePieces(lines, i, end);
            List<Piece> translated = translateParagraphPieces(merged, translator, sig);
            if (translated != null) {
                outLines.add(translated);
                anyChanged = true;
            } else {
                for (int k = i; k <= end; k++) {
                    outLines.add(lines.get(k));
                }
                sig.append('U').append(i).append('-').append(end).append(';');
            }
            i = end + 1;
        }

        if (!anyChanged) {
            return new ResolvedPage(rawPage, "pending:" + sig, false);
        }
        return new ResolvedPage(assembleLines(outLines), "zh:" + sig.toString().hashCode() + ":" + sig.length(), true);
    }

    private static List<Piece> translateClickableLine(
            List<Piece> line, Function<String, String> translator, StringBuilder sig) {
        List<Piece> out = new ArrayList<>(line.size());
        boolean changed = false;
        for (Piece p : line) {
            String raw = p.text();
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || isPureServerGlyph(trimmed)
                    || !Normalizer.hasLatinLetter(trimmed) || Normalizer.isMostlyCjk(trimmed)
                    || TextTranslator.looksLikeCommandOrUrl(trimmed)) {
                out.add(p);
                continue;
            }
            NameGuard.Masked masked = NameGuard.mask(trimmed);
            String zh = NameGuard.isOnlyPlaceholders(masked.text()) ? null : translator.apply(masked.text());
            if (zh != null && !zh.isBlank() && !zh.equalsIgnoreCase(masked.text())
                    && (!masked.hasCommandToken()
                    || (masked.allCommandTokensPresent(zh) && !CORRUPTED_SLASH_ZH.matcher(zh).find()))) {
                String restored = TermFix.apply(Normalizer.sanitize(masked.restore(zh))).trim();
                restored = ASCII_ELLIPSIS_AFTER_CJK.matcher(restored).replaceAll("$1\u2026\u2026");
                String rebuiltText = preserveOuterSpaces(raw, trimmed, restored);
                Style st = translateHoverIfNeeded(TextTranslator.cjkStyle(p.style()), translator);
                out.add(new Piece(rebuiltText, st, false));
                sig.append('C').append(restored.hashCode()).append(';');
                changed = true;
            } else {
                out.add(p);
            }
        }
        return changed ? out : null;
    }

    private static List<Piece> translateParagraphPieces(
            List<Piece> pieces, Function<String, String> translator, StringBuilder sig) {
        List<Piece> flat = new ArrayList<>(pieces.size());
        for (Piece p : pieces) {
            splitPuaAndText(p, flat);
        }
        Style baseStyle = dominantStyle(flat);
        List<List<Piece>> puaRuns = new ArrayList<>();
        StringBuilder proto = new StringBuilder();
        int idx = 0;
        while (idx < flat.size()) {
            Piece p = flat.get(idx);
            if (isPureServerGlyph(p.text())) {
                List<Piece> run = new ArrayList<>();
                run.add(p);
                while (idx + 1 < flat.size() && isPureServerGlyph(flat.get(idx + 1).text())) {
                    run.add(flat.get(++idx));
                }
                int slot = puaRuns.size();
                puaRuns.add(run);
                proto.append("\u2039@").append(slot).append('\u203A');
            } else {
                proto.append(p.text());
            }
            idx++;
        }
        String rawProto = proto.toString();
        String trimmed = rawProto.trim();
        if (trimmed.isEmpty() || !Normalizer.hasLatinLetter(trimmed)) {
            return null;
        }
        NameGuard.Masked nameMasked = NameGuard.mask(trimmed);
        int nameCount = nameMasked.tokens().size();
        StringBuilder finalMasked = new StringBuilder(nameMasked.text().length() + 16);
        Matcher sm = Pattern.compile("\u2039@(\\d+)\u203A").matcher(nameMasked.text());
        int last = 0;
        while (sm.find()) {
            finalMasked.append(nameMasked.text(), last, sm.start());
            int puaIdx = Integer.parseInt(sm.group(1));
            finalMasked.append("{{").append(nameCount + puaIdx).append("}}");
            last = sm.end();
        }
        finalMasked.append(nameMasked.text(), last, nameMasked.text().length());
        String query = finalMasked.toString().trim();
        if (NameGuard.isOnlyPlaceholders(query)) {
            return null;
        }
        String zh = translator.apply(query);
        if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(query)) {
            return null;
        }
        if (nameMasked.hasCommandToken()
                && (!nameMasked.allCommandTokensPresent(zh) || CORRUPTED_SLASH_ZH.matcher(zh).find())) {
            return null;
        }
        // 确保所有 PUA 占位符完好保留
        for (int s = 0; s < puaRuns.size(); s++) {
            int ph = nameCount + s;
            if (!zh.contains("{{" + ph + "}}") && !zh.contains("{{ " + ph + " }}")
                    && !zh.contains("\uff5b\uff5b" + ph + "\uff5d\uff5d")) {
                return null;
            }
        }
        String cleanZh = MULTI_WS_BOOK.matcher(
                TermFix.apply(Normalizer.sanitize(zh)).replace('\n', ' ')).replaceAll(" ").trim();
        cleanZh = ASCII_ELLIPSIS_AFTER_CJK.matcher(cleanZh).replaceAll("$1\u2026\u2026");

        Style cjkBase = TextTranslator.cjkStyle(baseStyle);
        List<Piece> out = new ArrayList<>();
        // 保留段落前导空白缩进（例如居中空格或首行缩进）
        int leadWs = 0;
        while (leadWs < rawProto.length() && rawProto.charAt(leadWs) == ' ') {
            leadWs++;
        }
        if (leadWs > 0) {
            out.add(new Piece(rawProto.substring(0, leadWs), cjkBase, false));
        }

        Matcher pm = PLACEHOLDER_PATTERN.matcher(cleanZh);
        int pos = 0;
        while (pm.find()) {
            if (pm.start() > pos) {
                out.add(new Piece(cleanZh.substring(pos, pm.start()), cjkBase, false));
            }
            String numStr = pm.group(1) != null ? pm.group(1) : pm.group(2);
            int phIdx = Integer.parseInt(numStr);
            if (phIdx >= 0 && phIdx < nameCount) {
                out.add(new Piece(nameMasked.tokens().get(phIdx), cjkBase, true));
            } else {
                int puaIdx = phIdx - nameCount;
                if (puaIdx >= 0 && puaIdx < puaRuns.size()) {
                    out.addAll(puaRuns.get(puaIdx));
                } else {
                    out.add(new Piece(pm.group(), cjkBase, true));
                }
            }
            pos = pm.end();
        }
        if (pos < cleanZh.length()) {
            out.add(new Piece(cleanZh.substring(pos), cjkBase, false));
        }
        sig.append('T').append(cleanZh.hashCode()).append(';');
        return out;
    }

    private static Style translateHoverIfNeeded(Style st, Function<String, String> translator) {
        if (st == null || !(st.getHoverEvent() instanceof HoverEvent.ShowText showText)) {
            return st;
        }
        Component hc = showText.value();
        if (hc == null) {
            return st;
        }
        String raw = Normalizer.clean(hc.getString()).trim();
        if (raw.isEmpty() || !Normalizer.hasLatinLetter(raw) || Normalizer.isMostlyCjk(raw)) {
            return st;
        }
        String zh = translator.apply(raw);
        if (zh == null || zh.isBlank() || zh.equalsIgnoreCase(raw)) {
            return st;
        }
        Component zhComp = Component.literal(TermFix.apply(Normalizer.sanitize(zh)).trim())
                .setStyle(TextTranslator.cjkStyle(hc.getStyle()));
        return st.withHoverEvent(new HoverEvent.ShowText(zhComp));
    }

    private static boolean canMergeHardWrappedLine(List<Piece> prev, List<Piece> next) {
        if (hasAnyClickEvent(prev) || hasAnyClickEvent(next)) {
            return false;
        }
        String p = concatPlain(prev).trim();
        String n = concatPlain(next).trim();
        if (p.isEmpty() || n.isEmpty() || !Normalizer.hasLatinLetter(n) || Normalizer.isMostlyCjk(n)) {
            return false;
        }
        if (BULLET_START.matcher(p).find() || BULLET_START.matcher(n).find()) {
            return false;
        }
        Style ps = dominantStyle(prev);
        Style ns = dominantStyle(next);
        if (!Objects.equals(ps.getColor(), ns.getColor())
                || ps.isBold() != ns.isBold()
                || ps.isItalic() != ns.isItalic()) {
            return false;
        }
        // 短标题行（如 "Chapter 1"）或以句号/问号/感叹号/冒号结尾的行不和下一行强行合并
        if (p.length() < 16 && (p.endsWith(":") || !Character.isLowerCase(n.charAt(0)))) {
            return false;
        }
        char last = p.charAt(p.length() - 1);
        if ((last == '.' || last == '!' || last == '?' || last == ':') && !p.endsWith("...")) {
            return false;
        }
        return true;
    }

    private static List<Piece> mergeLinePieces(List<List<Piece>> lines, int start, int end) {
        List<Piece> merged = new ArrayList<>();
        for (int k = start; k <= end; k++) {
            List<Piece> lp = lines.get(k);
            if (lp.isEmpty()) {
                continue;
            }
            if (!merged.isEmpty()) {
                String prevEnd = merged.get(merged.size() - 1).text();
                String nextStart = lp.get(0).text();
                if (!prevEnd.endsWith(" ") && !nextStart.startsWith(" ")) {
                    merged.add(new Piece(" ", dominantStyle(lp), false));
                }
            }
            merged.addAll(lp);
        }
        return merged;
    }

    private static List<List<Piece>> splitIntoLines(Component msg) {
        List<List<Piece>> lines = new ArrayList<>();
        lines.add(new ArrayList<>());
        msg.visit((style, part) -> {
            if (part == null || part.isEmpty()) {
                return Optional.empty();
            }
            Style st = style == null ? Style.EMPTY : style;
            String normalized = part.replace("\r\n", "\n").replace('\r', '\n');
            int start = 0;
            int idx;
            while ((idx = normalized.indexOf('\n', start)) >= 0) {
                if (idx > start) {
                    lines.get(lines.size() - 1).add(new Piece(normalized.substring(start, idx), st, false));
                }
                lines.add(new ArrayList<>());
                start = idx + 1;
            }
            if (start < normalized.length()) {
                lines.get(lines.size() - 1).add(new Piece(normalized.substring(start), st, false));
            }
            return Optional.empty();
        }, Style.EMPTY);
        return lines;
    }

    private static MutableComponent assembleLines(List<List<Piece>> lines) {
        MutableComponent out = Component.empty();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                out.append(Component.literal("\n"));
            }
            for (Piece p : lines.get(i)) {
                if (!p.text().isEmpty()) {
                    out.append(Component.literal(p.text()).setStyle(p.style()));
                }
            }
        }
        return out;
    }

    private static boolean hasAnyClickEvent(List<Piece> pieces) {
        for (Piece p : pieces) {
            if (p.style().getClickEvent() != null) {
                return true;
            }
        }
        return false;
    }

    private static String concatPlain(List<Piece> pieces) {
        StringBuilder sb = new StringBuilder();
        for (Piece p : pieces) {
            sb.append(p.text());
        }
        return sb.toString();
    }

    private static String preserveOuterSpaces(String raw, String trimmed, String translated) {
        int start = raw.indexOf(trimmed);
        if (start < 0) {
            return translated;
        }
        return raw.substring(0, start) + translated + raw.substring(start + trimmed.length());
    }

    private static Style dominantStyle(List<Piece> pieces) {
        Style best = Style.EMPTY;
        int bestLen = -1;
        for (Piece p : pieces) {
            if (isPureServerGlyph(p.text())) {
                continue;
            }
            int len = p.text().trim().length();
            if (len > bestLen) {
                bestLen = len;
                best = p.style();
            }
        }
        return best;
    }

    private static void splitPuaAndText(Piece p, List<Piece> out) {
        String s = p.text();
        if (s == null || s.isEmpty()) {
            return;
        }
        int start = 0;
        boolean curPua = isServerGlyph(s.charAt(0));
        for (int i = 1; i < s.length(); i++) {
            boolean pua = isServerGlyph(s.charAt(i));
            if (pua != curPua) {
                out.add(new Piece(s.substring(start, i), p.style(), curPua));
                start = i;
                curPua = pua;
            }
        }
        out.add(new Piece(s.substring(start), p.style(), curPua));
    }

    private static boolean isServerGlyph(char c) {
        return (c >= 0xA000 && c <= 0xD7FF) || (c >= 0xE000 && c <= 0xF8FF) || Character.isSurrogate(c);
    }

    private static boolean isPureServerGlyph(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!isServerGlyph(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
