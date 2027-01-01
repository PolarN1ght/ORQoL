package com.linguafranca.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 内部语义锚点与占位符零泄漏守卫（Single Source of Truth）：
 * <p>
 * 统一拦截并清洗所有可能从免费机翻（Bing LLM / Google HTML / GTX / MyMemory）或大模型泄漏的内部标签：
 * <ul>
 *   <li>标准与变异锚点：{@code <a id=0>}、{@code <span id=0>}、{@code <b id=0>}、{@code <一个 id=0>}、{@code < a id=0>}、
 *       {@code 《a id=0》}、{@code <id=0>}、{@code <p id="L0">} 及对应闭合标签；</li>
 *   <li>微软字典残留：{@code <mstrans:dictionary ...>} / {@code </mstrans:dictionary>} / {@code &lt;mstrans:...}；</li>
 *   <li>传统占位符残留：{@code [[T0]]} / {@code [[O0]]} / {@code 【【T0】】}；</li>
 *   <li>严格保留合法颜文字（{@code <3}、{@code </3}、{@code >:D}、{@code >_<}）与允许场景下的 Wynncraft 原色标签 {@code <c1>...</c1>}。</li>
 * </ul>
 */
public final class MarkupGuard {
    /** 匹配任意包含 id=/href=/编号= 的内部锚点开标签（含 Bing LLM 把 &lt;a id=0&gt; 翻成 &lt;一个 id=0&gt; / &lt; a id=0&gt; 等任意变异）。 */
    public static final Pattern ANY_ID_ANCHOR_TAG = Pattern.compile(
            "(?i)[<\uFF1C\u300A\u3008]\\s*[^>\uFF1E\u300B\u3009<\\r\\n]{0,20}(?:\\b(?:id|href)|\u7f16\u53f7)\\s*[=\uFF1D:\uff1a]\\s*[\"\u201C\u201D']?[L]?\\d+[\"\u201C\u201D']?[^>\uFF1E\u300B\u3009<\\r\\n]{0,24}[>\uFF1E\u300B\u3009]");

    /** 匹配任意内部闭合标签（&lt;/a&gt;、&lt;/span&gt;、&lt;/b&gt;、&lt;/p&gt;、&lt;/一个&gt; 等；绝不误伤 &lt;/3 或 &lt;//3 颜文字）。 */
    public static final Pattern ANY_CLOSE_INTERNAL_TAG = Pattern.compile(
            "(?i)[<\uFF1C\u300A\u3008]\\s*[/\uFF0F]\\s*(?:a|span|b|p|div|font|mstrans(?::dictionary)?|\u4e00\u4e2a|\u4e00|\u7532|\u9879)\\s*[>\uFF1E\u300B\u3009]");

    /** 匹配孤立的 &lt;a ...&gt; / &lt;span ...&gt; / &lt;p ...&gt; / &lt;b ...&gt; 内部开标签（不含普通 &lt;3 或 &lt;c1&gt;）。 */
    public static final Pattern ANY_OPEN_INTERNAL_TAG = Pattern.compile(
            "(?i)[<\uFF1C\u300A\u3008]\\s*(?:(?:a|span|b|p)(?:\\s+[^>\uFF1E\u300B\u3009<\\r\\n]{0,40})?|a(?:id|href)\\s*[=\uFF1D][^>\uFF1E\u300B\u3009<\\r\\n]{0,40})[>\uFF1E\u300B\u3009]");

    /** 匹配 &lt;mstrans:dictionary ...&gt; 包装层与孤立残留。 */
    public static final Pattern MSTRANS_WRAP = Pattern.compile(
            "(?is)[<\uFF1C\u300A\u3008]\\s*mstrans:dictionary\\b[^>\uFF1E\u300B\u3009]*[>\uFF1E\u300B\u3009](.*?)[<\uFF1C\u300A\u3008]\\s*[/\uFF0F]\\s*mstrans:dictionary\\s*[>\uFF1E\u300B\u3009]");
    public static final Pattern MSTRANS_ORPHAN = Pattern.compile(
            "(?is)[<\uFF1C\u300A\u3008]\\s*[/\uFF0F]?\\s*mstrans(?::dictionary)?(?:\\s+[^>\uFF1E\u300B\u3009]{0,160})?[>\uFF1E\u300B\u3009]");

    /** 匹配残留的传统术语占位符 [[T0]] / [[O0]] / 【【T0】】。 */
    public static final Pattern LEGACY_BRACKET_TOKEN = Pattern.compile(
            "[\\[\\u3010\\uff3b]\\s*[\\[\\u3010\\uff3b]\\s*[TtOo]\\s*\\d+\\s*[\\]\\u3011\\uff3d]\\s*[\\]\\u3011\\uff3d]");

    /** 匹配未被解码的内部 HTML 锚点转义实体。 */
    private static final Pattern ESCAPED_INTERNAL_ENTITY = Pattern.compile(
            "(?i)&lt;\\s*/?\\s*(?:a|span|b|p|mstrans:)\\b");

    /** 匹配变异/损坏的锚点开标签（非标准 &lt;a/span/b id=N&gt;，如 &lt;一个 id=0&gt;、&lt; a id=0&gt;、&lt;p id=L0&gt;、mstrans:）。 */
    private static final Pattern CORRUPTED_ANCHOR_TAG = Pattern.compile(
            "(?i)(?:mstrans:|"
                    + "[<\uFF1C\u300A\u3008]\\s*p\\s+id\\s*[=\uFF1D]|"
                    + "[<\uFF1C\u300A\u3008]\\s*(?:[^a-zA-Z/\\s>\\uFF1E\\u300B\\u3009][^>\\uFF1E\\u300B\\u3009<\\r\\n]{0,12}\\s+)?(?:id|href|\u7f16\u53f7)\\s*[=\uFF1D:\uff1a]\\s*[\"\u201C\u201D']?\\d|"
                    + "[<\uFF1C\u300A\u3008]\\s+[/\uFF0F]?(?:a|span|b)\\s+(?:id|href)\\s*[=\uFF1D]|"
                    + "[<\uFF1C\u300A\u3008]\\s*[/\uFF0F]\\s*(?:\u4e00\u4e2a|\u4e00|\u7532|\u9879)\\s*[>\uFF1E\u300B\u3009])");

    /** 匹配非法的 &lt;c1&gt; / &lt;/c1&gt;（当不允许颜色标签时用于清洗）。 */
    private static final Pattern COLOR_TAG = Pattern.compile("(?i)</?c\\d+>");

    private MarkupGuard() {
    }

    /** 检查原始 MT 返回在还原前是否已出现变异/损坏的内部标签（如 &lt;一个 id=0&gt;、mstrans:、残留 &lt;p id=L0&gt;）。 */
    public static boolean hasCorruptedAnchor(String rawMtOutput) {
        if (rawMtOutput == null || rawMtOutput.isEmpty()) {
            return false;
        }
        return CORRUPTED_ANCHOR_TAG.matcher(rawMtOutput).find();
    }

    /** 检查已还原的最终译文是否仍残留任何内部标签、转义锚点或未消费占位符。 */
    public static boolean hasLeakedMarkup(String text, boolean allowColorTags) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        if (text.contains("mstrans:")) {
            return true;
        }
        if (text.indexOf('&') >= 0 && ESCAPED_INTERNAL_ENTITY.matcher(text).find()) {
            return true;
        }
        if ((text.indexOf('[') >= 0 || text.indexOf('\u3010') >= 0 || text.indexOf('\uff3b') >= 0)
                && LEGACY_BRACKET_TOKEN.matcher(text).find()) {
            return true;
        }
        if (hasAnyOpenBracket(text)) {
            if (ANY_ID_ANCHOR_TAG.matcher(text).find()
                    || ANY_CLOSE_INTERNAL_TAG.matcher(text).find()
                    || ANY_OPEN_INTERNAL_TAG.matcher(text).find()) {
                return true;
            }
            if (!allowColorTags && COLOR_TAG.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    /** 终极零泄漏屏幕清洗：剥除任何残余内部标签/占位符，严格保留 &lt;3、&lt;/3、&gt;:D、&gt;_&lt; 与允许的 &lt;c1&gt;。 */
    public static String stripLeakedMarkup(String text, boolean allowColorTags) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = text;
        if (out.indexOf('&') >= 0 && ESCAPED_INTERNAL_ENTITY.matcher(out).find()) {
            out = out.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
        }
        if (out.contains("mstrans:")) {
            out = MSTRANS_WRAP.matcher(out).replaceAll("$1");
            out = MSTRANS_ORPHAN.matcher(out).replaceAll("");
        }
        if (hasAnyOpenBracket(out)) {
            out = ANY_ID_ANCHOR_TAG.matcher(out).replaceAll("");
            out = ANY_CLOSE_INTERNAL_TAG.matcher(out).replaceAll("");
            out = ANY_OPEN_INTERNAL_TAG.matcher(out).replaceAll("");
            if (!allowColorTags && (out.contains("<c") || out.contains("</c"))) {
                out = COLOR_TAG.matcher(out).replaceAll("");
            }
        }
        if (out.indexOf('[') >= 0 || out.indexOf('\u3010') >= 0 || out.indexOf('\uff3b') >= 0) {
            out = LEGACY_BRACKET_TOKEN.matcher(out).replaceAll("");
        }
        return out;
    }

    /** 检查还原前原始译文里是否存在未闭合的锚点开标签（开标签数 != 闭标签数）。 */
    public static boolean hasUnbalancedAnchors(String rawMtOutput) {
        if (rawMtOutput == null || !hasAnyOpenBracket(rawMtOutput)) {
            return false;
        }
        int opens = 0;
        Matcher om = ANY_ID_ANCHOR_TAG.matcher(rawMtOutput);
        while (om.find()) {
            String tag = om.group();
            // 排除 <p id="L0"> 段落外框（只统计术语锚点）
            if (!tag.toLowerCase(java.util.Locale.ROOT).matches("(?i)^[<\\uFF1C\\u300A\\u3008]\\s*p\\b.*")) {
                opens++;
            }
        }
        if (opens == 0) {
            return false;
        }
        int closes = 0;
        Matcher cm = ANY_CLOSE_INTERNAL_TAG.matcher(rawMtOutput);
        while (cm.find()) {
            String tag = cm.group().toLowerCase(java.util.Locale.ROOT);
            if (!tag.contains("/p") && !tag.contains("\uff0fp")) {
                closes++;
            }
        }
        return opens != closes;
    }

    private static boolean hasAnyOpenBracket(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<' || c == '\uFF1C' || c == '\u300A' || c == '\u3008') {
                return true;
            }
        }
        return false;
    }
}
