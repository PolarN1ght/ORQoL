package com.linguafranca.free;

import com.linguafranca.NameGuard;
import com.linguafranca.core.MarkupGuard;
import com.linguafranca.core.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 免费机器翻译通道的通用质量与锚点守卫：
 * <ul>
 *   <li>HTML 语义锚点偏移/还原、完备性检查；</li>
 *   <li>{@code {{0}}} 占位符修复与完备性检查；</li>
 *   <li>误判小语种音译乱码识别（{@link #isPhoneticGibberish}）；</li>
 *   <li>英文千位价格（{@code 225k}/{@code 2.5k}）防 10 倍误翻与单位统一（{@link #repairMisscaledKUnits}）。</li>
 * </ul>
 */
public final class FreeQualityGuard {
    private static final Pattern MANGLED_PLACEHOLDER = Pattern.compile(
            "[{\uff5b]\\s*[{\uff5b]\\s*(\\d+)\\s*[}\uff5d]\\s*[}\uff5d]");
    private static final Pattern BING_ANCHOR_ID = Pattern.compile(
            "(?i)([<\uFF1C\u300A\u3008]\\s*(?:(?:a|span|b)\\s+(?:id|href)|(?:a|span|b)(?:id|href))\\s*[=\uFF1D]\\s*[\"\u201C\u201D']?)(\\d+)([\"\u201C\u201D']?)");
    private static final Pattern ORIG_K_PRICE = Pattern.compile("(?i)(?<![A-Za-z0-9.])(\\d+(?:\\.\\d+)?)k(?![A-Za-z0-9])");
    private static final Pattern ORIG_M_PRICE = Pattern.compile("(?i)(?<![A-Za-z0-9.])(\\d+(?:\\.\\d+)?)\\s*(?:m|mil|million)(?![A-Za-z0-9])");
    private static final Pattern ZH_QIAN_UNIT = Pattern.compile("(?<![0-9.])(\\d+(?:\\.\\d+)?)\\s*\u5343");
    private static final Pattern ZH_WAN_UNIT = Pattern.compile("(?<![0-9.])(\\d+(?:\\.\\d+)?)\\s*\u4e07");
    /** 识别免费 NMT 对陌生外语词的循环复读幻觉（如 {@code roga roga -> 如此如此如此如此...}）。 */
    private static final Pattern REPETITION_HALLUCINATION = Pattern.compile("([\\u4E00-\\u9FFF]{1,4}?)\\1{3,}");
    private static final String LAUGH_OR_EXCLAIM_CJK = "哈呵啊哦嗯嘿哎哟哇呜嘻";

    /** 国际服公屏高频真实语种（命中这些语种的检测结果默认可信）。 */
    private static final Set<String> TRUSTED_CHAT_LANGS = Set.of(
            "en", "fr", "es", "de", "pt", "pl", "ru", "uk", "ja", "ko",
            "hr", "sr", "bs", "cs", "sk", "nl", "tr", "vi", "th", "sv", "no", "da", "fi"
    );
    /** Google/Bing 误判小语种或音译怪词时高频出现的纯音译汉字集合。 */
    private static final String TRANSLIT_SYLLABLE_CHARS =
            "阿埃艾奥巴贝比博布查达哒德蒂迪多法菲弗加格哈汉赫基吉卡克科拉勒雷利洛鲁玛梅米莫姆纳娜尼诺帕佩皮普萨塞斯塔特蒂瓦维韦西希亚伊扎兹罗尔顿盖翁瑙什内文乌赖迈";

    private FreeQualityGuard() {
    }

    public static boolean hasAnyOpenAngleBracket(String s) {
        if (s == null) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<' || c == '\uFF1C' || c == '\u300A' || c == '\u3008') {
                return true;
            }
        }
        return false;
    }

    public static boolean hasAllAnchorIds(String text, int expectedCount) {
        if (expectedCount <= 0) {
            return true;
        }
        if (text == null || !hasAnyOpenAngleBracket(text) || MarkupGuard.hasCorruptedAnchor(text)) {
            return false;
        }
        for (int i = 0; i < expectedCount; i++) {
            Pattern idPat = Pattern.compile(
                    "(?i)[<\uFF1C\u300A\u3008]\\s*(?:a|span|b)\\s+id\\s*[=\uFF1D]\\s*[\"\u201C\u201D']?" + i + "(?![0-9])");
            if (!idPat.matcher(text).find()) {
                return false;
            }
        }
        return true;
    }

    public static String offsetAnchorIds(String line, int base) {
        if (line == null || base == 0 || line.indexOf('<') < 0) {
            return line == null ? "" : line;
        }
        Matcher m = BING_ANCHOR_ID.matcher(line);
        if (!m.find()) {
            return line;
        }
        StringBuilder sb = new StringBuilder(line.length() + 16);
        int last = 0;
        do {
            sb.append(line, last, m.start());
            int id = Integer.parseInt(m.group(2));
            sb.append(m.group(1)).append(base + id).append(m.group(3));
            last = m.end();
        } while (m.find());
        sb.append(line, last, line.length());
        return sb.toString();
    }

    public static String restoreOffsetAnchorIds(String line, int base) {
        if (line == null || line.isEmpty() || !hasAnyOpenAngleBracket(line)) {
            return line == null ? "" : line;
        }
        Matcher m = BING_ANCHOR_ID.matcher(line);
        if (!m.find()) {
            return line;
        }
        StringBuilder sb = new StringBuilder(line.length());
        int last = 0;
        do {
            sb.append(line, last, m.start());
            int id = Integer.parseInt(m.group(2));
            if (id < base || id >= base + 100) {
                // 跨行标签串线：返回空串触发上层单行补翻
                return "";
            }
            sb.append(m.group(1)).append(id - base).append(m.group(3));
            last = m.end();
        } while (m.find());
        sb.append(line, last, line.length());
        return sb.toString();
    }

    public static boolean hasAllPlaceholders(String orig, String translated) {
        if (orig == null || orig.indexOf("{{") < 0) {
            return true;
        }
        String repaired = repairPlaceholders(orig, translated);
        Matcher m = MANGLED_PLACEHOLDER.matcher(orig);
        while (m.find()) {
            if (!repaired.contains("{{" + m.group(1) + "}}")) {
                return false;
            }
        }
        return true;
    }

    /** 修复免费译文里可能被插入空格或全角花括号的 {{0}} 占位符，确保 NameGuard 精准还原。 */
    public static String repairPlaceholders(String source, String translated) {
        if (translated == null || source == null || !source.contains("{{")) {
            return translated;
        }
        return MANGLED_PLACEHOLDER.matcher(translated).replaceAll("{{$1}}");
    }

    /**
     * 识别免费机翻对短陌生词/小语种/拉丁转写外语产生的“强行音译乱码”
     * （如 {@code ah k -> it:阿克}、{@code noajak -> hi:诺亚克}、{@code ti bez broni -> bg:蒂贝兹布罗尼}、
     * {@code mace oshte ne e dobaven -> 重锤·奥什特·内·多巴文}、{@code davai da upgreidvash -> 达瓦伊达乌普格赖德瓦什}）。
     */
    public static boolean isPhoneticGibberish(String src, String zh, String detectedLang) {
        if (src == null || zh == null) {
            return false;
        }
        String cleanZh = zh.trim();
        if (cleanZh.isEmpty() || isPureLaughOrExclaimCjk(cleanZh)) {
            return false;
        }
        if (isRepetitionHallucination(src, cleanZh)) {
            return true;
        }
        if (cleanZh.length() > 18 || src.trim().length() > 36) {
            return false;
        }
        // 含中文句内分句标点（，。；：）的正常长句不按音译乱码判定
        if (cleanZh.indexOf('\uff0c') >= 0 || cleanZh.indexOf('\u3002') >= 0
                || cleanZh.indexOf('\uff1b') >= 0 || cleanZh.indexOf('\uff1a') >= 0) {
            return false;
        }
        int cjkCount = 0;
        int translitCount = 0;
        int middleDotCount = 0;
        for (int i = 0; i < cleanZh.length(); i++) {
            char c = cleanZh.charAt(i);
            if (c == '\u00b7') {
                middleDotCount++;
            } else if (Normalizer.isCjk(c)) {
                cjkCount++;
                if (TRANSLIT_SYLLABLE_CHARS.indexOf(c) >= 0) {
                    translitCount++;
                }
            }
        }
        if (cjkCount < 2) {
            return false;
        }
        double ratio = (double) translitCount / cjkCount;
        // 连续中间点音译串（如 重锤·奥什特·内·多巴文 / 伊马什·李·罗加？），跳过含正常单点外文人名
        if (middleDotCount >= 2 && src.indexOf('\u00b7') < 0 && cjkCount >= 4 && ratio >= 0.50) {
            return true;
        }
        boolean untrustedLang = detectedLang != null && !detectedLang.isBlank()
                && !TRUSTED_CHAT_LANGS.contains(detectedLang.toLowerCase(Locale.ROOT));
        if (untrustedLang && ratio >= 0.65) {
            return true;
        }
        if (cjkCount >= 4 && ratio >= 0.85) {
            return true;
        }
        String trimmedSrc = src.trim();
        boolean singleWord = trimmedSrc.indexOf(' ') < 0 && trimmedSrc.length() >= 3 && trimmedSrc.length() <= 14;
        return singleWord && cjkCount >= 2 && cjkCount <= 3 && translitCount == cjkCount
                && !trimmedSrc.equalsIgnoreCase("krampus") && !trimmedSrc.equalsIgnoreCase("detlas")
                && !trimmedSrc.equalsIgnoreCase("almuj") && !trimmedSrc.equalsIgnoreCase("llevigar")
                && !trimmedSrc.equalsIgnoreCase("rodoroc") && !trimmedSrc.equalsIgnoreCase("ahmsord");
    }

    /** 识别 NMT 循环复读幻觉：连续 4 遍以上重复 1~4 字汉字片段且占整句汉字 >=75%（如 "如此×12"），排除 "哈哈哈" 等正常拟声短词。 */
    public static boolean isRepetitionHallucination(String src, String zh) {
        if (zh == null || zh.length() < 6) {
            return false;
        }
        Matcher m = REPETITION_HALLUCINATION.matcher(zh);
        if (!m.find()) {
            return false;
        }
        String unit = m.group(1);
        int runLen = m.end() - m.start();
        if (isAllInSet(unit, LAUGH_OR_EXCLAIM_CJK)) {
            return false;
        }
        int totalCjk = 0;
        for (int i = 0; i < zh.length(); i++) {
            if (Normalizer.isCjk(zh.charAt(i))) {
                totalCjk++;
            }
        }
        return totalCjk >= 6 && runLen * 4 >= totalCjk * 3;
    }

    private static boolean isPureLaughOrExclaimCjk(String s) {
        int cjk = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Normalizer.isCjk(c)) {
                cjk++;
                if (LAUGH_OR_EXCLAIM_CJK.indexOf(c) < 0) {
                    return false;
                }
            }
        }
        return cjk >= 2;
    }

    private static boolean isAllInSet(String s, String set) {
        for (int i = 0; i < s.length(); i++) {
            if (set.indexOf(s.charAt(i)) < 0) {
                return false;
            }
        }
        return !s.isEmpty();
    }

    /**
     * 修正免费机翻对英文千位价格（如 {@code 225k}、{@code 45k}、{@code 2.5k}）的经典数量级错误与拗口译法：
     * <ul>
     *   <li>必应偶发把 {@code 225k} 误翻成 10 倍大的 {@code 225万}（原文并无 {@code 2250k} 或 {@code 2.25m}），自动纠回 {@code 225k}；</li>
     *   <li>必应/Google 常把 {@code 45k}/{@code 2.5k} 译成拗口的 {@code 45千}/{@code 2.5千}，自动统一为游戏公屏习惯的 {@code 45k}/{@code 2.5k}。</li>
     * </ul>
     */
    public static String repairMisscaledKUnits(String orig, String zh) {
        if (orig == null || zh == null || orig.isEmpty() || zh.isEmpty()) {
            return zh;
        }
        if (zh.indexOf('\u5343') < 0 && zh.indexOf('\u4e07') < 0) {
            return zh;
        }
        List<Double> origKVals = new ArrayList<>();
        Matcher km = ORIG_K_PRICE.matcher(orig);
        while (km.find()) {
            try {
                origKVals.add(Double.parseDouble(km.group(1)));
            } catch (NumberFormatException ignored) {
            }
        }
        if (origKVals.isEmpty()) {
            return zh;
        }
        List<Double> origMVals = new ArrayList<>();
        Matcher mm = ORIG_M_PRICE.matcher(orig);
        while (mm.find()) {
            try {
                origMVals.add(Double.parseDouble(mm.group(1)));
            } catch (NumberFormatException ignored) {
            }
        }
        String out = zh;
        if (out.indexOf('\u5343') >= 0) {
            Matcher qm = ZH_QIAN_UNIT.matcher(out);
            if (qm.find()) {
                StringBuffer sb = new StringBuffer(out.length());
                do {
                    String numStr = qm.group(1);
                    String repl = qm.group(0);
                    try {
                        double v = Double.parseDouble(numStr);
                        if (containsApprox(origKVals, v)) {
                            repl = numStr + "k";
                        }
                    } catch (NumberFormatException ignored) {
                    }
                    qm.appendReplacement(sb, Matcher.quoteReplacement(repl));
                } while (qm.find());
                qm.appendTail(sb);
                out = sb.toString();
            }
        }
        if (out.indexOf('\u4e07') >= 0) {
            Matcher wm = ZH_WAN_UNIT.matcher(out);
            if (wm.find()) {
                StringBuffer sb = new StringBuffer(out.length());
                do {
                    String numStr = wm.group(1);
                    String repl = wm.group(0);
                    try {
                        double v = Double.parseDouble(numStr);
                        if (containsApprox(origKVals, v)
                                && !containsApprox(origKVals, v * 10.0)
                                && !containsApprox(origMVals, v / 100.0)) {
                            repl = numStr + "k";
                        }
                    } catch (NumberFormatException ignored) {
                    }
                    wm.appendReplacement(sb, Matcher.quoteReplacement(repl));
                } while (wm.find());
                wm.appendTail(sb);
                out = sb.toString();
            }
        }
        return out;
    }

    private static boolean containsApprox(List<Double> vals, double target) {
        for (double v : vals) {
            if (Math.abs(v - target) < 1e-6) {
                return true;
            }
        }
        return false;
    }
}
