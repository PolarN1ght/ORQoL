package com.linguafranca.core;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** 品牌/货币/服务器专有名词的兜底修正（同步纠正已有本地缓存中的旧译名）。 */
public final class TermFix {
    private static final Map<String, String> TERMS = new LinkedHashMap<>();

    static {
        TERMS.put("or-bucks", "OR币");
        TERMS.put("or bucks", "OR币");
        TERMS.put("orbucks", "OR币");
        TERMS.put("or-buck", "OR币");
        // 模型曾把 OR-Bucks 拆成「OR + Bucks」翻成“或币”，这里一并纠正
        TERMS.put("或币", "OR币");
        TERMS.put("或 币", "OR币");
        TERMS.put("or币", "OR币");
        // Origin Realms 常用术语统一（实时覆盖旧缓存，无需手动清缓存）
        TERMS.put("完成几率", "炫彩几率");
        TERMS.put("完成概率", "炫彩概率");
        TERMS.put("段位", "等级");
        // LF 旧聊天缓存中 Yielding enchant 的误译。单独的“屈服”仍是普通动词。
        TERMS.put("屈服附魔", "增产附魔");
        // 会员等级名保留大写英文（仅命中明确等级语境，不影响普通词如“精英怪/神话品质”）
        TERMS.put("必须是精英", "必须是 ELITE");
        TERMS.put("必须为精英", "必须为 ELITE");
        TERMS.put("需要精英", "需要 ELITE");
        TERMS.put("精英等级", "ELITE 等级");
        TERMS.put("精英会员", "ELITE 会员");
        TERMS.put("必须是神话", "必须是 MYTHIC");
        TERMS.put("必须为神话", "必须为 MYTHIC");
        TERMS.put("需要神话", "需要 MYTHIC");
        TERMS.put("神话等级", "MYTHIC 等级");
        TERMS.put("神话会员", "MYTHIC 会员");
        TERMS.put("必须是终极", "必须是 ULTRA");
        TERMS.put("必须是超级", "必须是 ULTRA");
        TERMS.put("终极等级", "ULTRA 等级");
        TERMS.put("超级等级", "ULTRA 等级");
        TERMS.put("终极会员", "ULTRA 会员");
        TERMS.put("超级会员", "ULTRA 会员");
        TERMS.put("必须是专业", "必须是 PRO");
        TERMS.put("专业等级", "PRO 等级");
        TERMS.put("专业会员", "PRO 会员");
    }

    /** 文本不含可疑字符时直接返回，避免每帧创建字符串。 */
    public static String guard(String text) {
        if (text == null || text.indexOf('\u6216') < 0) {
            return text;
        }
        return apply(text);
    }

    private static final java.util.regex.Pattern ARTIFACT = java.util.regex.Pattern.compile(
            "(?i)(?<![a-z0-9_])artifacts?(?![a-z0-9_])");
    private static final java.util.regex.Pattern STAFF_PICK = java.util.regex.Pattern.compile(
            "(?i)(?<![a-z0-9_])staff\\s*pick(?![a-z0-9_])");

    private static final java.util.regex.Pattern GESTURE = java.util.regex.Pattern.compile(
            "(?i)(?<![a-z0-9_/@])gestures?(?![a-z0-9_])");
    private static final java.util.regex.Pattern RINGLEADER = java.util.regex.Pattern.compile(
            "(?i)(?<![a-z0-9_/@])ringleader(?![a-z0-9_])");

    private static final java.util.regex.Pattern RINGLEADER_OFFER = java.util.regex.Pattern.compile(
            "(?i)(?:festive\\s+ringleader|ringleader\\s+(?:bundle|hat|staff|epaulettes|fireworks|skin|promo|stuff)\\b)");

    // Only repair translations paired with the English game term, never rendered Chinese,
    // usernames, commands or outbound messages. Covers fresh machine text and old LF caches.
    public static String cosmetics(String source, String value) {
        if (source == null || value == null) return value;
        if (value.contains("手势") && GESTURE.matcher(source).find()) value = value.replace("手势", "动作");
        if ((value.contains("头目") || value.contains("马戏团主") || value.contains("领队"))
                && RINGLEADER.matcher(source).find() && RINGLEADER_OFFER.matcher(source).find())
            value = value.replace("马戏团主", "团长").replace("头目", "团长").replace("领队", "团长");
        return value;
    }

    private static final java.util.regex.Pattern CREDIT = java.util.regex.Pattern.compile(
            "由\\h*([A-Za-z0-9_]{3,16})\\h*(?:制作|绘制)");

    /** Only fix old machine choices backed by the corresponding English game term. */
    public static String game(String source, String value) {
        if (source == null || value == null) return value;
        // Legacy cache keys are lowercase. Copy a credited name's casing from the server.
        if (source.regionMatches(true, 0, "by ", 0, 3) && value.startsWith("由")) {
            var credit = CREDIT.matcher(value);
            if (credit.matches() && credit.group(1).equalsIgnoreCase(source.substring(3)))
                return value.substring(0, credit.start(1)) + source.substring(3) + value.substring(credit.end(1));
        }
        if (value.contains("神器") && ARTIFACT.matcher(source).find()) value = value.replace("神器", "文物");
        if ((value.contains("精选法杖") || value.contains("员工精选")) && STAFF_PICK.matcher(source).find())
            value = value.replace("精选法杖", "官方精选").replace("员工精选", "官方精选");
        return cosmetics(source, value);
    }

    private TermFix() {
    }

    /** 文本是否包含任何需要检查术语替换的首字符，大多数正常译文直接零分配返回。 */
    private static boolean mayNeedFix(String text) {
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            switch (c) {
                case 'o', 'O', '或', '完', '段', '屈', '必', '需', '精', '神', '终', '超', '专', '以' -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return false;
    }

    public static String apply(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        if (text.indexOf('\u00a7') >= 0) {
            text = net.minecraft.ChatFormatting.stripFormatting(text);
            if (text == null || text.isEmpty()) {
                return text;
            }
        }
        if (!mayNeedFix(text)) {
            return text;
        }
        String out = text;
        String lower = out.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> e : TERMS.entrySet()) {
            String target = e.getKey();
            int idx = lower.indexOf(target);
            if (idx >= 0) {
                out = replaceAllAt(out, lower, target, e.getValue(), idx);
                lower = out.toLowerCase(Locale.ROOT);
            }
        }
        out = replaceAether(out);
        return out;
    }

    /** 把“以太”统一修正为 MC 通用译名“天境”，但避开“以太网 / 以太坊”。 */
    private static String replaceAether(String text) {
        int idx = text.indexOf("以太");
        if (idx < 0) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        int from = 0;
        while (idx >= 0) {
            int after = idx + 2;
            char next = after < text.length() ? text.charAt(after) : 0;
            sb.append(text, from, idx);
            if (next == '网' || next == '坊') {
                sb.append("以太");
            } else {
                sb.append("天境");
            }
            from = after;
            idx = text.indexOf("以太", from);
        }
        sb.append(text, from, text.length());
        return sb.toString();
    }

    private static String replaceAllAt(String text, String lower, String target, String replacement, int firstIdx) {
        StringBuilder sb = new StringBuilder(text.length() + 8);
        int from = 0;
        int idx = firstIdx;
        while (idx >= 0) {
            sb.append(text, from, idx).append(replacement);
            from = idx + target.length();
            idx = lower.indexOf(target, from);
        }
        sb.append(text, from, text.length());
        return sb.toString();
    }
}
