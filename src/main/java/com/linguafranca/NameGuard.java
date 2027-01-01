package com.linguafranca;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;

/**
 * 玩家名保护：翻译前把已知玩家名换成 {{0}} 占位符，翻完再还原。
 * 名字来源：自己 + Tab 列表 + 配置里 protectedNames + 从拍卖/寄售等标签行学习到的名字。
 */
public final class NameGuard {
    private static volatile List<String> names = List.of();
    private static volatile long refreshedAt;

    /** 从“卖家: xxx / 由 xxx 制作”这类行里学到的名字。 */
    private static final Set<String> LEARNED = ConcurrentHashMap.newKeySet();

    private NameGuard() {
    }

    public record Masked(String text, List<String> tokens) {
        public String restore(String out) {
            if (out == null || tokens.isEmpty()) {
                return out;
            }
            String s = out;
            for (int i = 0; i < tokens.size(); i++) {
                String val = tokens.get(i);
                s = s.replace("{{" + i + "}}", val);
                s = s.replace("{{ " + i + " }}", val);
                s = s.replace("\uff5b\uff5b" + i + "\uff5d\uff5d", val);
            }
            return s;
        }

        public boolean hasCommandToken() {
            for (String t : tokens) {
                if (t.startsWith("/")) {
                    return true;
                }
            }
            return false;
        }

        public boolean allCommandTokensPresent(String rawTranslated) {
            if (rawTranslated == null || tokens.isEmpty()) {
                return true;
            }
            for (int i = 0; i < tokens.size(); i++) {
                String val = tokens.get(i);
                if (!val.startsWith("/")) {
                    continue;
                }
                boolean hasPlaceholder = rawTranslated.contains("{{" + i + "}}")
                        || rawTranslated.contains("{{ " + i + " }}")
                        || rawTranslated.contains("\uff5b\uff5b" + i + "\uff5d\uff5d");
                if (!hasPlaceholder && !rawTranslated.toLowerCase(Locale.ROOT).contains(val.toLowerCase(Locale.ROOT))) {
                    return false;
                }
            }
            return true;
        }
    }

    public static List<String> knownNames() {
        long now = System.currentTimeMillis();
        List<String> cached = names;
        if (now - refreshedAt < 5000 && !cached.isEmpty()) {
            return cached;
        }
        LinkedHashSet<String> set = new LinkedHashSet<>();
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.player != null) {
                set.add(mc.player.getGameProfile().name());
            }
            ClientPacketListener conn = mc == null ? null : mc.getConnection();
            if (conn != null) {
                for (PlayerInfo info : conn.getOnlinePlayers()) {
                    if (info != null && info.getProfile() != null) {
                        set.add(info.getProfile().name());
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            LinguaConfig cfg = LinguaConfig.get();
            if (cfg != null && cfg.protectedNames != null) {
                for (String extra : cfg.protectedNames) {
                    if (extra != null && !extra.isBlank()) {
                        set.add(extra.trim());
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        set.addAll(LEARNED);
        List<String> list = new ArrayList<>();
        for (String n : set) {
            if (n != null && n.length() >= 3) {
                list.add(n);
            }
        }
        list.sort((a, b) -> Integer.compare(b.length(), a.length()));
        names = list;
        refreshedAt = now;
        return list;
    }

    /**
     * 标签行：仅匹配明确带冒号的标签（如 {@code Seller: [ELITE] Extracted}、{@code 卖家：shaofish}）
     * 或行首独立署名（{@code Crafted by Extracted}、{@code 由 Extracted 制作}），
     * 避免把 {@code Player settings}、{@code Sort by price}、{@code ... by clicking toggle} 里的普通英文词误学成玩家名。
     */
    private static final Pattern COLON_LABEL_EN = Pattern.compile(
            "(?i)(?:^|[\\s\\uE000-\\uF8FF•·▪▸►|])(?:seller|owner|player|buyer|author|sold\\s+by|crafted\\s+by|made\\s+by)\\s*[:：]\\s*(.+)$");
    private static final Pattern COLON_LABEL_ZH = Pattern.compile(
            "(?:^|[\\s\\uE000-\\uF8FF•·▪▸►|])(?:卖家|买家|所有者|玩家|作者|店主|制作者|持有者)\\s*[:：]\\s*(.+)$");
    private static final Pattern STANDALONE_BY_EN = Pattern.compile(
            "(?i)^[\\s\\uE000-\\uF8FF\\uA000-\\uD7FF\\u200B-\\u200D•·▪▸►*-]*(?:sold|crafted|made)\\s+by\\s+(?:[\\uE000-\\uF8FF\\uA000-\\uD7FF\\u200B-\\u200D]+\\s*|\\[[A-Za-z0-9_+\\s-]{1,12}\\]\\s*)?([A-Za-z0-9_]{3,16})\\s*$");
    private static final Pattern STANDALONE_BY_ZH = Pattern.compile(
            "^[\\s\\uE000-\\uF8FF\\uA000-\\uD7FF\\u200B-\\u200D•·▪▸►*-]*由\\s*(?:[\\uE000-\\uF8FF\\uA000-\\uD7FF\\u200B-\\u200D]+\\s*|\\[[A-Za-z0-9_+\\s-]{1,12}\\]\\s*)?([A-Za-z0-9_]{3,16})\\s*(?:制作|出售|打造|创建|编写|持有)\\s*$");
    private static final Pattern LEADING_LABEL_PREFIX = Pattern.compile(
            "^(?:[\\s\\uE000-\\uF8FF\\uA000-\\uD7FF\\u200B-\\u200D]+|\\[[A-Za-z0-9_+\\s-]{1,12}\\])+");
    private static final Pattern FIRST_HANDLE_TOKEN = Pattern.compile("^([A-Za-z0-9_]{3,16})(.*)$");
    private static final Pattern LOWER_PROSE_WORD = Pattern.compile("^[a-z]{2,16}$");

    private static final Set<String> COMMON_NON_NAME_WORDS = Set.of(
            "settings", "setting", "toggle", "toggles", "toggleable", "options", "option",
            "permissions", "permission", "controls", "button", "mode", "general", "default", "custom",
            "online", "offline", "none", "unknown", "anonymous", "empty", "null", "loading",
            "public", "private", "global", "local", "server", "system", "anyone", "everyone", "nobody", "someone",
            "admin", "staff", "mod", "helper", "player", "players", "owner", "owners", "leader",
            "member", "members", "trusted", "resident", "residents", "visitor", "visitors",
            "friend", "friends", "seller", "buyer", "author", "vip", "pro", "mvp", "elite", "ultra", "mythic", "media",
            "realm", "realms", "home", "homes", "spawn", "warp", "warps", "world", "aether", "nether", "end",
            "chat", "menu", "shop", "store", "buy", "sell", "price", "cost", "rubies", "coins", "tokens",
            "click", "clicking", "left", "right", "shift", "hold", "press", "open", "close", "view", "edit",
            "reset", "save", "cancel", "confirm", "back", "next", "prev", "previous", "help", "info",
            "list", "search", "filter", "sort", "refresh", "reload", "status", "profile", "title", "name", "color",
            "access", "rank", "ranks", "tier", "level", "badge", "badges", "quest", "quests", "event", "events",
            "reward", "rewards", "claim", "collect", "crate", "crates", "bundle", "bundles",
            "item", "items", "block", "blocks", "tool", "tools", "armor", "weapon", "weapons",
            "cosmetic", "cosmetics", "wardrobe", "outfit", "outfits", "finish", "finishes",
            "auction", "auctions", "trade", "gift", "mail", "inbox", "party", "guild", "team",
            "the", "and", "for", "with", "from", "into", "onto", "over", "under", "about",
            "this", "that", "these", "those", "you", "your", "yours", "can", "will", "must", "may", "not",
            "all", "any", "some", "more", "less", "only", "just", "also", "here", "there",
            "when", "where", "what", "which", "who", "how", "why",
            "true", "false", "yes", "off", "enabled", "disabled", "active", "inactive", "random", "locked", "unlocked",
            "time", "hour", "hours", "day", "days", "min", "mins", "sec", "secs", "ago",
            "never", "always", "every", "each", "once", "twice", "per", "new", "old", "top", "max",
            "add", "remove", "delete", "clear", "copy", "paste", "send", "use", "type", "run", "set", "get",
            "show", "hide", "allow", "deny", "accept", "decline", "invite", "kick", "ban", "unban",
            "unblock", "mute", "unmute", "trust", "untrust", "promote", "demote", "leave", "join", "visit",
            "teleport", "request", "requests", "pending", "sent", "received",
            "visibility", "payment", "message", "messages", "invitation", "invitations", "mention", "mentions",
            "discord", "link", "unlink", "game", "games", "rule", "rules", "combining", "crafting"
    );

    private static boolean isCommonNonNameWord(String token) {
        return token == null || COMMON_NON_NAME_WORDS.contains(token.toLowerCase(Locale.ROOT));
    }

    private static String extractFirstLabeledHandle(String rawTail) {
        if (rawTail == null || rawTail.isEmpty()) {
            return null;
        }
        String tail = LEADING_LABEL_PREFIX.matcher(rawTail).replaceFirst("").trim();
        if (tail.isEmpty()) {
            return null;
        }
        Matcher m = FIRST_HANDLE_TOKEN.matcher(tail);
        if (!m.matches()) {
            return null;
        }
        String cand = m.group(1);
        if (isCommonNonNameWord(cand)) {
            return null;
        }
        // 若后面紧跟 2 个及以上纯小写英文普通词（如 "Seller: click here to list items"），视为说明句子而非玩家名
        String rest = m.group(2).trim();
        if (!rest.isEmpty() && !rest.startsWith("(") && !rest.startsWith("（")) {
            int proseWords = 0;
            for (String w : WHITESPACE.split(rest)) {
                String cleaned = NON_ASCII_LETTER.matcher(w).replaceAll("");
                if (LOWER_PROSE_WORD.matcher(cleaned).matches()) {
                    proseWords++;
                    if (proseWords >= 2) {
                        return null;
                    }
                }
            }
        }
        return cand;
    }

    /** 从“卖家: [ELITE] Extracted”这类行里把名字抠出来并记住，之后所有翻译都会保护它。 */
    // Scope social IDs to explicit fields. "Hidden" and "Not Linked" are UI states.
    private static final Pattern SOCIAL = Pattern.compile(
            "(?i)\\b(?:discord|twitter|twitch|youtube|tiktok|instagram|steam|github|ign|username|handle)"
            + "\\h*[:：]\\h*(?!(?:not\\h+(?:linked|set|connected|available)|unlinked|hidden|private|none|disabled|unknown)\\b)"
            + "(@?[a-z0-9._-]{2,40}(?:#\\d{4})?)(?=$|[\\s\\p{Co}|,])");
    private static final Pattern PROFILE = Pattern.compile(
            "(?i)(?<![a-z0-9_])([a-z0-9_]{3,16})['’]s?\\h+(?:profile|realm|island|shop|auctions)\\b");
    private static final Pattern EMOTES = Pattern.compile("(?::[:]?+[A-Za-z][A-Za-z0-9_+-]{0,39}:)+");
    private static final Pattern CHAT_LINE = Pattern.compile("^([a-zA-Z0-9_]{3,16})\\h*[:：]\\h+.+$");
    public static boolean isInternalOutput(String s) {
        return s != null && (s.startsWith("[译]") || s.startsWith("[译发]") || s.startsWith("[OR+]")
                || s.startsWith("[Lingua Franca]") || s.matches("^\\{\\{\\d+}}[:：]\\s+.+$"));
    }
    static boolean isChatLine(String s) {
        if (isInternalOutput(s)) return true;
        var m = CHAT_LINE.matcher(s);
        return m.matches() && (isKnownName(m.group(1)) || m.group(1).matches(".*[0-9_].*|[A-Z]?[a-z]+[A-Z].*"));
    }
    // These are server labels, not account names. Masking and learning must agree.
    private static boolean staticProfileLabel(String line, Matcher match) {
        String field = match.group().replace('’', '\'');
        return field.equalsIgnoreCase("user's auctions") && line.regionMatches(true, match.start() - 5, "view ", 0, 5)
                || field.equalsIgnoreCase("player's realm") && line.regionMatches(true, match.start() - 14, "visit another ", 0, 14)
                || field.equalsIgnoreCase("friend's realm") && line.startsWith("===", match.start() - 3)
                        && line.startsWith("===", match.end());
    }

    private static String protectFields(String s, Pattern pattern, List<String> tokens) {
        Matcher m = pattern.matcher(s);
        int last = 0;
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            if (pattern == PROFILE && staticProfileLabel(s, m)) continue;
            out.append(s, last, m.start(1)).append("{{").append(tokens.size()).append("}}");
            tokens.add(m.group(1));
            last = m.end(1);
        }
        return last == 0 ? s : out.append(s, last, s.length()).toString();
    }

    public static Set<String> protectedTokens(String line) {
        Set<String> out = new java.util.HashSet<>();
        if (line == null || line.isEmpty()) {
            return out;
        }
        for (Pattern pattern : List.of(SOCIAL, PROFILE, EMOTES)) {
            Matcher extra = pattern.matcher(line);
            while (extra.find()) {
                if (pattern == PROFILE && staticProfileLabel(line, extra)) continue;
                out.add(extra.group(pattern == EMOTES ? 0 : 1));
            }
        }
        Matcher mEn = COLON_LABEL_EN.matcher(line);
        if (mEn.find()) {
            String h = extractFirstLabeledHandle(mEn.group(1));
            if (h != null) {
                out.add(h);
            }
        }
        Matcher mZh = COLON_LABEL_ZH.matcher(line);
        if (mZh.find()) {
            String h = extractFirstLabeledHandle(mZh.group(1));
            if (h != null) {
                out.add(h);
            }
        }
        Matcher mByEn = STANDALONE_BY_EN.matcher(line);
        if (mByEn.matches()) {
            String h = mByEn.group(1);
            if (!isCommonNonNameWord(h)) {
                out.add(h);
            }
        }
        Matcher mByZh = STANDALONE_BY_ZH.matcher(line);
        if (mByZh.matches()) {
            String h = mByZh.group(1);
            if (!isCommonNonNameWord(h)) {
                out.add(h);
            }
        }
        if (!out.isEmpty()) {
            if (LEARNED.size() > 4096) {
                LEARNED.clear();
            }
            if (LEARNED.addAll(out)) {
                refreshedAt = 0L;
            }
        }
        // A separately styled key or subcommand must survive the per-run fallback.
        // Keep it local to this hint. Never learn it as a player's name.
        Matcher key = KEY_ARGUMENT.matcher(line);
        while (key.find()) out.add(key.group());
        if (line.indexOf('/') >= 0) {
            List<String> commands = new ArrayList<>();
            maskSlashCommands(line, commands, COMMAND_LINE_PREFIX.matcher(line).find());
            for (String command : commands) {
                out.add(command);
                for (String word : command.split("\\h+")) out.add(word);
            }
        }
        return out;
    }

    private static final Pattern NON_ASCII_LETTER = Pattern.compile("[^A-Za-z]");
    private static final Pattern HANDLE_CHARS = Pattern.compile("[A-Za-z0-9_]+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    /** 主动学习一个玩家名（如离线好友头颅），立即刷新 knownNames 缓存。 */
    public static boolean learn(String name) {
        if (name == null) {
            return false;
        }
        String t = name.trim();
        if (t.length() < 3 || t.length() > 16 || !HANDLE_CHARS.matcher(t).matches() || isCommonNonNameWord(t)) {
            return false;
        }
        if (LEARNED.size() > 4096) {
            LEARNED.clear();
        }
        if (LEARNED.add(t)) {
            refreshedAt = 0L;
            return true;
        }
        return false;
    }

    /** 提取当前行语境中的会员等级名（仅用于本行跨子节点保护，不写入全局 LEARNED）。 */
    public static Set<String> contextRankTokens(String line) {
        if (line == null || line.length() < 3) {
            return Set.of();
        }
        Set<String> out = null;
        Matcher m1 = RANK_TIER_AFTER_CUE.matcher(line);
        Matcher badge = SERVER_BADGE.matcher(line);
        while (badge.find()) {
            if (out == null) out = new java.util.HashSet<>();
            out.add(badge.group(1) + (badge.group(2) == null ? "" : badge.group(2)));
        }
        while (m1.find()) {
            if (out == null) {
                out = new java.util.HashSet<>();
            }
            out.add(m1.group(1) + (m1.group(2) == null ? "" : m1.group(2)));
        }
        Matcher m2 = RANK_TIER_BEFORE_RANK.matcher(line);
        while (m2.find()) {
            if (out == null) {
                out = new java.util.HashSet<>();
            }
            out.add(m2.group(1) + (m2.group(2) == null ? "" : m2.group(2)));
        }
        return out == null ? Set.of() : out;
    }

    /** 这个词是否看起来就是某个玩家名（用于逐段翻译时跳过）。 */
    public static boolean isKnownName(String text) {
        if (text == null) {
            return false;
        }
        String t = text.trim();
        if (t.length() < 3) {
            return false;
        }
        for (String name : knownNames()) {
            if (name.equalsIgnoreCase(t)) {
                return true;
            }
        }
        return false;
    }

    /** 整段就是一个玩家名（Lore 里单独一行的“卖家”等）。 */
    public static boolean isOnlyName(String text) {
        return isKnownName(text);
    }

    private static final Pattern INLINE_URL = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_@])(?:"
                    + "https?://[^\\s<>\"'\\uff09\\u3011\\]]+"
                    + "|www\\.[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+(?:/[^\\s<>\"'\\uff09\\u3011\\]]*)?"
                    + "|[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.(?:com|net|org|io|gg|tv|me|cn|dev|xyz|co)(?:/[^\\s<>\"'\\uff09\\u3011\\]]*)?"
                    + ")"
    );
    private static final Pattern COMMAND_LINE_PREFIX = Pattern.compile(
            "(?i)^\\s*(?:(?:cmd|command|usage|alias|aliases|run|type|\u547d\u4ee4|\u6307\u4ee4|\u7528\u6cd5)\\s*[:\\uff1a]\\s*)?/[A-Za-z]"
    );
    private static final String COMMAND_HEAD = "/[A-Za-z][A-Za-z0-9_:-]{0,31}";
    // Parenthesized hints have an explicit end. Mask all their arguments in the same pass
    // as ordinary slash commands so mixed lines keep their placeholder order.
    private static final Pattern SLASH_COMMAND = Pattern.compile(
            "(?<=[(（])(?:/\\?|" + COMMAND_HEAD + "(?:\\h+[A-Za-z0-9_:-]+)*)(?=[)）])"
            + "|(?:^|(?<=[\\s:\\uff1a\"'`\\u201c\\u2018(\\uff08\\[\\u3010,\\uff0c;\\uff1b|]))" + COMMAND_HEAD);
    private static final Pattern SUBCMD_WORD = Pattern.compile("^\\s+([a-z][a-z0-9_-]{0,24})(?![A-Za-z0-9_'-])");
    // Only explicit key instructions. "Hold Shift" and "press F3" have reviewed whole-line translations.
    private static final Pattern KEY_ARGUMENT = Pattern.compile(
            "(?i)(?<=\\bpress |\\bhold |\\bhit |\\bkey: )(?:esc|alt|ctrl|tab|page (?:up|down)|home|end|insert"
            + "|delete|space|enter|backspace)(?![a-z0-9_-])");
    // Embedded commands do not have a closing delimiter. Limit extra words to their own
    // command so prose like "use /friend to add ..." remains available for translation.
    private static final Pattern COMMAND_ARGS = Pattern.compile(
            "(?i)(?:/ah\\h+find|/navigator\\h+(?:worlds|realms)|/(?:g|gesture)\\h+wave"
            + "|/orqol\\h+(?:fish|lang|music|macro|brush|cosmetics|alert|protect|hud|streak|discord|interact"
            + "|cull|safe|skins|statue|tint|finish|gesture|backswag|debug|config|info|help)"
            + "(?:\\h+(?:on|off|start|stop|list|set|toggle|reload|dump|import|tracks|scale|pos|offset|reset|test))?)"
            + "(?![a-z0-9_-])");
    private static final Pattern AT_MENTION = Pattern.compile("(?<![A-Za-z0-9_])@[A-Za-z0-9_]{3,16}(?![A-Za-z0-9_])");
    private static final Pattern RANK_TIER_ALL_CAPS = Pattern.compile(
            "(?<![A-Za-z0-9_{])(VIP|PRO|MVP|ELITE|ULTRA|MYTHIC)(\\+)?(?![A-Za-z0-9_}])");
    private static final Pattern PRO_TIP_AHEAD = Pattern.compile("(?i)^\\s+TIP\\b");
    private static final Pattern SERVER_BADGE = Pattern.compile(
            "(?i)(?:\\[|【|•\\s*|(?:current |your )?rank:\\s*)(VIP|PRO|MVP|ELITE|ULTRA|MYTHIC|MEDIA|CREATOR|OWNER|PLAYER|GUIDE|STAFF|TEAM|ADMIN|MOD|SR\\.?\\s*MOD)(\\+)?(?=]|】|\\s|$)");
    private static final Pattern RANK_TIER_AFTER_CUE = Pattern.compile(
            "(?i)\\b(?:must\\s+be|requires?|needs?|unlock(?:ed)?\\s+(?:at|with|by)|earn\\s+(?:the\\s+)?|upgrade\\s+to|only\\s+for|at\\s+least|exclusive\\s+to)\\s+(VIP|PRO|MVP|ELITE|ULTRA|MYTHIC)(\\+)?(?![A-Za-z0-9_}])");
    private static final Pattern RANK_TIER_BEFORE_RANK = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_{])(VIP|PRO|MVP|ELITE|ULTRA|MYTHIC)(\\+)?(?=\\s+ranks?\\b|\\+)");
    private static final Pattern HANDLE_TOKEN = Pattern.compile("(?<![A-Za-z0-9_{])([A-Za-z0-9_]{3,16})(?![A-Za-z0-9_}])");
    private static final Pattern GAME_CODE_TOKEN = Pattern.compile("(?i)^(?:v|mk|t|tier|lv|lvl|hp|mp|xp|f|x|r|p|s)\\d+$");
    private static final Pattern PURE_PLACEHOLDERS = Pattern.compile("^[\\s\\p{Punct}\\u3000-\\u303F\\uFF00-\\uFFEF]*(?:\\{\\{\\d+\\}\\}[\\s\\p{Punct}\\u3000-\\u303F\\uFF00-\\uFFEF]*)+$");
    private static final Pattern PLACEHOLDER_SPAN = Pattern.compile("\\{\\{\\d+\\}\\}");

    private static final Set<String> NON_SUBCMD_WORDS = Set.of(
            "a", "an", "the", "and", "or", "but", "if", "then", "when", "while", "to", "for",
            "with", "from", "in", "on", "at", "of", "by", "as", "is", "are", "was", "were", "be",
            "will", "can", "could", "should", "would", "do", "does", "did", "me", "you", "him",
            "her", "us", "them", "it", "my", "your", "his", "our", "their", "this", "that",
            "here", "there", "now", "again", "instead", "please", "pls", "plz", "ty", "thx",
            "command", "commands", "cmd", "menu", "before", "after", "once", "soon", "not", "no",
            "yes", "so", "just", "too", "also", "still", "only", "very", "like", "about", "more",
            "less", "all", "any", "some", "into", "onto", "over", "under", "u", "ur"
    );

    private static final Set<String> COMMON_SUBCMDS = Set.of(
            "tp", "teleport", "invite", "inv", "kick", "ban", "unban", "trust", "untrust",
            "add", "remove", "rem", "set", "del", "delete", "list", "info", "help", "open",
            "close", "view", "visit", "join", "leave", "accept", "deny", "decline", "create",
            "reset", "claim", "unclaim", "sell", "buy", "bid", "search", "player", "history",
            "listings", "spawn", "setspawn", "home", "homes", "sethome", "delhome", "chat",
            "toggle", "on", "off", "confirm", "cancel", "link", "unlink", "give", "take",
            "pay", "send", "reload", "settings", "access", "members", "role", "promote",
            "demote", "warp", "warps", "name", "rename", "color", "status", "block", "unblock",
            "friend", "friends", "party", "disband", "transfer", "owner", "resident", "trusted",
            "public", "private", "preset", "redeem", "withdraw", "gift", "equip", "preview"
    );

    public static boolean isOnlyPlaceholders(String maskedText) {
        return maskedText != null && PURE_PLACEHOLDERS.matcher(maskedText).matches();
    }

    public static Masked mask(String text) {
        if (text == null || text.isEmpty()) {
            return new Masked(text == null ? "" : text, List.of());
        }
        String s = text;
        List<String> tokens = new ArrayList<>();

        // 1. 网址与域名（先于斜杠命令，避免把 https://.../path 里的 /path 当成命令）
        s = maskUrls(s, tokens);
        if (s.indexOf(':') >= 0 || s.indexOf('：') >= 0) {
            s = protectFields(s, SOCIAL, tokens);
            s = maskSimplePattern(s, EMOTES, tokens);
        }
        if (s.indexOf(39) >= 0 || s.indexOf('’') >= 0) s = protectFields(s, PROFILE, tokens);
        // 2. Minecraft 斜杠命令（如 /realm invite、/auction、/msg、/ah player）
        s = maskSlashCommands(s, tokens, COMMAND_LINE_PREFIX.matcher(text).find());
        s = maskSimplePattern(s, KEY_ARGUMENT, tokens);
        // 3. @提及
        s = maskSimplePattern(s, AT_MENTION, tokens);
        // 3.5 服务器会员等级名（全大写 VIP/PRO/MVP/ELITE/ULTRA/MYTHIC，或紧邻等级提示词时保留大写英文）
        s = maskRankTiers(s, tokens);
        // 4. 在线/配置/已学习的已知玩家名
        for (String name : knownNames()) {
            int from = 0;
            while (true) {
                int idx = indexOfIgnoreCase(s, name, from);
                if (idx < 0) {
                    break;
                }
                int end = idx + name.length();
                boolean leftOk = idx == 0 || !isNameChar(s.charAt(idx - 1));
                boolean rightOk = end >= s.length() || !isNameChar(s.charAt(end));
                if (leftOk && rightOk && !isInsidePlaceholder(s, idx, end)) {
                    String originalCase = s.substring(idx, end);
                    String token = "{{" + tokens.size() + "}}";
                    s = s.substring(0, idx) + token + s.substring(end);
                    tokens.add(originalCase);
                    from = idx + token.length();
                } else {
                    from = idx + 1;
                }
            }
        }
        // 5. 离线玩家 ID（含下划线或字母+数字混合，如 mayor_mayo、D3struction88）
        s = maskHandles(s, tokens);
        return new Masked(s, tokens);
    }

    private static String maskUrls(String s, List<String> tokens) {
        if (s.indexOf('.') < 0 && !s.contains("://")) {
            return s;
        }
        Matcher m = INLINE_URL.matcher(s);
        StringBuilder sb = null;
        int last = 0;
        while (m.find()) {
            int start = m.start();
            int end = m.end();
            while (end > start && ".,!?;:)]}".indexOf(s.charAt(end - 1)) >= 0) {
                end--;
            }
            if (end <= start || isInsidePlaceholder(s, start, end)) {
                continue;
            }
            if (sb == null) {
                sb = new StringBuilder(s.length());
            }
            sb.append(s, last, start);
            sb.append("{{").append(tokens.size()).append("}}");
            tokens.add(s.substring(start, end));
            last = end;
        }
        if (sb == null) {
            return s;
        }
        sb.append(s, last, s.length());
        return sb.toString();
    }

    private static String maskSlashCommands(String s, List<String> tokens, boolean syntaxLine) {
        if (s.indexOf('/') < 0) {
            return s;
        }
        StringBuilder sb = null;
        int cursor = 0;
        Matcher m = SLASH_COMMAND.matcher(s);
        while (m.find(cursor)) {
            int start = m.start();
            int end = m.end();
            if (isInsidePlaceholder(s, start, end)) {
                cursor = end;
                continue;
            }
            Matcher args = COMMAND_ARGS.matcher(s).region(start, s.length());
            if (args.lookingAt()) end = Math.max(end, args.end());
            int subLimit = syntaxLine ? 3 : 2;
            int absorbed = 0;
            while (absorbed < subLimit && end < s.length()) {
                String tail = s.substring(end);
                Matcher sm = SUBCMD_WORD.matcher(tail);
                if (!sm.find()) {
                    break;
                }
                String word = sm.group(1);
                if (NON_SUBCMD_WORDS.contains(word)) {
                    break;
                }
                int candEnd = end + sm.end(1);
                if (!syntaxLine) {
                    boolean nextIsArg = looksLikeArgAhead(s, candEnd);
                    if (!nextIsArg && !COMMON_SUBCMDS.contains(word)) {
                        break;
                    }
                }
                end = candEnd;
                absorbed++;
            }
            if (sb == null) {
                sb = new StringBuilder(s.length());
            }
            sb.append(s, cursor, start);
            sb.append("{{").append(tokens.size()).append("}}");
            tokens.add(s.substring(start, end));
            cursor = end;
        }
        if (sb == null) {
            return s;
        }
        sb.append(s, cursor, s.length());
        return sb.toString();
    }

    private static boolean looksLikeArgAhead(String s, int pos) {
        int i = pos;
        while (i < s.length() && s.charAt(i) == ' ') {
            i++;
        }
        if (i >= s.length()) {
            return false;
        }
        char c = s.charAt(i);
        return c == '[' || c == '<' || c == '{' || (c >= '0' && c <= '9');
    }

    private static String maskSimplePattern(String s, Pattern pattern, List<String> tokens) {
        if (pattern == AT_MENTION && s.indexOf('@') < 0) {
            return s;
        }
        Matcher m = pattern.matcher(s);
        StringBuilder sb = null;
        int last = 0;
        while (m.find()) {
            int start = m.start();
            int end = m.end();
            if (isInsidePlaceholder(s, start, end)) {
                continue;
            }
            if (sb == null) {
                sb = new StringBuilder(s.length());
            }
            sb.append(s, last, start);
            sb.append("{{").append(tokens.size()).append("}}");
            tokens.add(s.substring(start, end));
            last = end;
        }
        if (sb == null) {
            return s;
        }
        sb.append(s, last, s.length());
        return sb.toString();
    }

    private static String maskRankTiers(String s, List<String> tokens) {
        if (s.length() < 3) {
            return s;
        }
        List<int[]> spans = null;
        spans = collectRankSpans(s, SERVER_BADGE, spans, false);
        spans = collectRankSpans(s, RANK_TIER_AFTER_CUE, spans, false);
        spans = collectRankSpans(s, RANK_TIER_BEFORE_RANK, spans, false);
        spans = collectRankSpans(s, RANK_TIER_ALL_CAPS, spans, true);
        if (spans == null || spans.isEmpty()) {
            return s;
        }
        spans.sort((a, b) -> {
            int c = Integer.compare(a[0], b[0]);
            return c != 0 ? c : Integer.compare(b[1], a[1]);
        });
        StringBuilder sb = new StringBuilder(s.length());
        int last = 0;
        for (int[] sp : spans) {
            int start = sp[0];
            int end = sp[1];
            if (start < last || isInsidePlaceholder(s, start, end)) {
                continue;
            }
            sb.append(s, last, start);
            sb.append("{{").append(tokens.size()).append("}}");
            tokens.add(s.substring(start, end));
            last = end;
        }
        if (last == 0) {
            return s;
        }
        sb.append(s, last, s.length());
        return sb.toString();
    }

    private static List<int[]> collectRankSpans(String s, Pattern pattern, List<int[]> spans, boolean skipProTip) {
        Matcher m = pattern.matcher(s);
        while (m.find()) {
            int start = m.start(1);
            int end = m.group(2) != null ? m.end(2) : m.end(1);
            if (skipProTip && "PRO".equals(m.group(1)) && m.group(2) == null
                    && end < s.length() && PRO_TIP_AHEAD.matcher(s.substring(end)).find()) {
                continue;
            }
            if (spans == null) {
                spans = new ArrayList<>(2);
            }
            spans.add(new int[]{start, end});
        }
        return spans;
    }

    private static String maskHandles(String s, List<String> tokens) {
        Matcher m = HANDLE_TOKEN.matcher(s);
        StringBuilder sb = null;
        int last = 0;
        while (m.find()) {
            String tok = m.group(1);
            boolean hasUnderscore = tok.indexOf('_') >= 0;
            boolean hasLetter = false;
            boolean hasDigit = false;
            for (int i = 0; i < tok.length(); i++) {
                char c = tok.charAt(i);
                if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                    hasLetter = true;
                } else if (c >= '0' && c <= '9') {
                    hasDigit = true;
                }
            }
            if (!hasLetter) {
                continue;
            }
            if (!hasUnderscore) {
                char first = tok.charAt(0);
                boolean startsWithLetter = (first >= 'A' && first <= 'Z') || (first >= 'a' && first <= 'z');
                if (!startsWithLetter || tok.length() < 4 || !hasDigit || GAME_CODE_TOKEN.matcher(tok).matches()) {
                    continue;
                }
            }
            int start = m.start(1);
            int end = m.end(1);
            if (isInsidePlaceholder(s, start, end)) {
                continue;
            }
            if (sb == null) {
                sb = new StringBuilder(s.length());
            }
            sb.append(s, last, start);
            sb.append("{{").append(tokens.size()).append("}}");
            tokens.add(tok);
            last = end;
        }
        if (sb == null) {
            return s;
        }
        sb.append(s, last, s.length());
        return sb.toString();
    }

    private static boolean isInsidePlaceholder(String s, int start, int end) {
        if (s.indexOf("{{") < 0) {
            return false;
        }
        Matcher m = PLACEHOLDER_SPAN.matcher(s);
        while (m.find()) {
            if (start < m.end() && end > m.start()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static int indexOfIgnoreCase(String haystack, String needle, int from) {
        String h = haystack.toLowerCase(Locale.ROOT);
        String n = needle.toLowerCase(Locale.ROOT);
        return h.indexOf(n, from);
    }
}
