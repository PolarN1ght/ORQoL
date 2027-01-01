package com.linguafranca.free;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linguafranca.core.MarkupGuard;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;

/**
 * 微软必应免费 LLM 翻译 HTTP 通道（{@code www.bing.com/ttranslatev3}）：
 * <ul>
 *   <li>自动维护 9 分钟会话令牌（IG / key / token）与 120s 冷却退避；</li>
 *   <li>支持 {@code textType=html} 与 {@code <p id="Lk">} 段落隔离批量请求，单行锚点编号按 {@code lineIdx * 100 + k} 偏移防串线。</li>
 * </ul>
 */
public final class BingWebClient implements BingMtTransport {
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final long COOLDOWN_MS = 120_000L;
    private static final long BING_TOKEN_TTL_MS = 9 * 60_000L;

    private static final Pattern BING_IG_PATTERN = Pattern.compile("IG:\"([A-F0-9]+)\"");
    private static final Pattern BING_PARAMS_PATTERN = Pattern.compile(
            "params_AbusePreventionHelper\\s*=\\s*\\[(\\d+),\"([^\"]+)\"");
    private static final Pattern BING_HTML_PARA = Pattern.compile(
            "(?is)<\\s*p\\s+id\\s*=\\s*\"?L(\\d+)\"?[^>]*>(.*?)</\\s*p\\s*>");

    private record BingSession(String ig, String key, String token, long fetchedAtMs) {
        boolean isFresh() {
            return System.currentTimeMillis() - fetchedAtMs < BING_TOKEN_TTL_MS;
        }
    }

    private final HttpClient http;
    private final Logger log;
    private volatile long cooldownUntil;
    private volatile BingSession session;
    private final Object lock = new Object();

    public BingWebClient(HttpClient http, Logger log) {
        this.http = http;
        this.log = log;
    }

    public boolean isAvailable() {
        return System.currentTimeMillis() >= cooldownUntil;
    }

    public void resetCooldown() {
        cooldownUntil = 0L;
    }

    /** 后台预热必应免费 LLM 会话令牌，避免玩家首次出站或翻译时多等首包握手。 */
    public void warmUpAsync() {
        CompletableFuture.runAsync(() -> {
            try {
                ensureSession();
            } catch (Throwable t) {
                log.debug("[lingua] bing warmup failed: {}", t.getClass().getSimpleName());
            }
        });
    }

    public List<String> tryBatch(List<String> lines, String fromLang, String toLang) {
        if (lines == null || lines.isEmpty()) {
            return List.of();
        }
        if (lines.size() == 1) {
            String single = trySingle(lines.get(0), fromLang, toLang, true);
            return single == null ? null : List.of(single);
        }
        StringBuilder joined = new StringBuilder(256);
        for (int i = 0; i < lines.size(); i++) {
            joined.append("<p id=\"L").append(i).append("\">")
                    .append(FreeQualityGuard.offsetAnchorIds(lines.get(i), i * 100))
                    .append("</p>");
        }
        String raw = trySingle(joined.toString(), fromLang, toLang, true);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String[] parsed = new String[lines.size()];
        Matcher pm = BING_HTML_PARA.matcher(raw);
        int matched = 0;
        while (pm.find()) {
            int idx;
            try {
                idx = Integer.parseInt(pm.group(1));
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (idx >= 0 && idx < lines.size() && parsed[idx] == null) {
                String body = pm.group(2).trim();
                if (body.contains("<p ") || body.contains("</p>") || MarkupGuard.hasCorruptedAnchor(body)) {
                    parsed[idx] = "";
                } else {
                    parsed[idx] = FreeQualityGuard.restoreOffsetAnchorIds(body, idx * 100);
                }
                matched++;
            }
        }
        if (matched == 0) {
            return null;
        }
        List<String> out = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            out.add(parsed[i] == null ? "" : parsed[i]);
        }
        return out;
    }

    public String trySingle(String text, String fromLang, String toLang, boolean htmlMode) {
        if (text == null || text.isBlank() || !isAvailable()) {
            return null;
        }
        BingSession s = ensureSession();
        if (s == null) {
            return null;
        }
        try {
            String url = "https://www.bing.com/ttranslatev3?isVertical=1&&IG="
                    + urlEncode(s.ig()) + "&IID=translator.5028";
            String form = "fromLang=" + urlEncode(fromLang)
                    + "&to=" + urlEncode(toLang)
                    + "&text=" + urlEncode(text)
                    + (htmlMode ? "&textType=html" : "")
                    + "&tryFetchingGenderDebiasedTranslations=true"
                    + "&token=" + urlEncode(s.token())
                    + "&key=" + urlEncode(s.key());
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .header("User-Agent", USER_AGENT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Referer", "https://www.bing.com/translator")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 200) {
                session = null;
                cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS;
                return null;
            }
            String parsed = parseResponse(res.body());
            if (parsed == null) {
                session = null;
                return null;
            }
            return parsed;
        } catch (Exception e) {
            log.debug("[lingua] free-chat bing failed: {}", e.getClass().getSimpleName());
            cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS;
            return null;
        }
    }

    private BingSession ensureSession() {
        BingSession cur = session;
        if (cur != null && cur.isFresh()) {
            return cur;
        }
        if (!isAvailable()) {
            return null;
        }
        synchronized (lock) {
            cur = session;
            if (cur != null && cur.isFresh()) {
                return cur;
            }
            if (!isAvailable()) {
                return null;
            }
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create("https://www.bing.com/translator"))
                        .timeout(Duration.ofSeconds(3))
                        .header("User-Agent", USER_AGENT)
                        .GET()
                        .build();
                HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (res.statusCode() != 200) {
                    cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS;
                    return null;
                }
                String html = res.body();
                Matcher igM = BING_IG_PATTERN.matcher(html);
                Matcher pM = BING_PARAMS_PATTERN.matcher(html);
                if (!igM.find() || !pM.find()) {
                    cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS;
                    return null;
                }
                BingSession fresh = new BingSession(igM.group(1), pM.group(1), pM.group(2), System.currentTimeMillis());
                session = fresh;
                return fresh;
            } catch (Exception e) {
                log.debug("[lingua] free-chat bing session failed: {}", e.getClass().getSimpleName());
                cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS;
                return null;
            }
        }
    }

    public static List<List<Integer>> partitionBatchIndices(List<Integer> indices, List<String> texts) {
        List<List<Integer>> chunks = new ArrayList<>();
        List<Integer> cur = new ArrayList<>();
        int curChars = 0;
        for (int idx : indices) {
            String s = texts.get(idx);
            int len = s == null ? 16 : s.length() + 16;
            if (!cur.isEmpty() && (cur.size() >= 6 || curChars + len > 920)) {
                chunks.add(cur);
                cur = new ArrayList<>();
                curChars = 0;
            }
            cur.add(idx);
            curChars += len;
        }
        if (!cur.isEmpty()) {
            chunks.add(cur);
        }
        return chunks;
    }

    public static String parseResponse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        JsonElement root = JsonParser.parseString(body);
        if (!root.isJsonArray()) {
            return null;
        }
        JsonArray arr = root.getAsJsonArray();
        if (arr.isEmpty() || !arr.get(0).isJsonObject()) {
            return null;
        }
        JsonObject first = arr.get(0).getAsJsonObject();
        if (!first.has("translations") || !first.get("translations").isJsonArray()) {
            return null;
        }
        JsonArray trs = first.getAsJsonArray("translations");
        if (trs.isEmpty() || !trs.get(0).isJsonObject()) {
            return null;
        }
        JsonObject tr0 = trs.get(0).getAsJsonObject();
        if (!tr0.has("text") || !tr0.get("text").isJsonPrimitive()) {
            return null;
        }
        String text = tr0.get("text").getAsString().trim();
        return text.isEmpty() ? null : text;
    }

    private static String urlEncode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
