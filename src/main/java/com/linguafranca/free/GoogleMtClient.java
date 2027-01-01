package com.linguafranca.free;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;

/**
 * Google Clients5（HTML 批量）+ Google GTX（纯文本单条）+ MyMemory（国内直连纯文本兜底）HTTP 通道与响应解析器。
 */
public final class GoogleMtClient implements GoogleMtTransport {
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final long COOLDOWN_MS = 120_000L;
    private static final int MAX_BATCH_ITEMS = 10;
    private static final int MAX_BATCH_QUERY_LEN = 1600;

    public record Clients5Item(String text, String detectedLang) {
    }

    private final HttpClient http;
    private final Logger log;
    private volatile long clients5CooldownUntil;
    private volatile long gtxCooldownUntil;

    public GoogleMtClient(HttpClient http, Logger log) {
        this.http = http;
        this.log = log;
    }

    public boolean isClients5Available() {
        return System.currentTimeMillis() >= clients5CooldownUntil;
    }

    public void markClients5Cooldown() {
        clients5CooldownUntil = System.currentTimeMillis() + COOLDOWN_MS;
    }

    public boolean isGtxAvailable() {
        return System.currentTimeMillis() >= gtxCooldownUntil;
    }

    public void markGtxCooldown() {
        gtxCooldownUntil = System.currentTimeMillis() + COOLDOWN_MS;
    }

    public void resetCooldowns() {
        clients5CooldownUntil = 0L;
        gtxCooldownUntil = 0L;
    }

    public List<Clients5Item> requestClients5Batch(List<String> chunk, String from, String to, boolean htmlFormat) {
        try {
            StringBuilder url = new StringBuilder(256);
            url.append("https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=")
                    .append(urlEncode(from))
                    .append("&tl=")
                    .append(urlEncode(to));
            if (htmlFormat) {
                url.append("&format=html");
            }
            for (String s : chunk) {
                url.append("&q=").append(urlEncode(s));
            }
            HttpRequest req = HttpRequest.newBuilder(URI.create(url.toString()))
                    .timeout(Duration.ofSeconds(3))
                    .header("User-Agent", USER_AGENT)
                    .GET()
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 200) {
                log.debug("[lingua] free-chat clients5 HTTP {}", res.statusCode());
                return null;
            }
            return parseClients5Detailed(res.body());
        } catch (Exception e) {
            log.debug("[lingua] free-chat clients5 failed: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    public String requestGtxSingle(String text, String from, String to) {
        try {
            String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl="
                    + urlEncode(from) + "&tl=" + urlEncode(to) + "&dt=t&q=" + urlEncode(text);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .header("User-Agent", USER_AGENT)
                    .GET()
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 200) {
                log.debug("[lingua] free-chat gtx HTTP {}", res.statusCode());
                return null;
            }
            return parseGtxResponse(res.body());
        } catch (Exception e) {
            log.debug("[lingua] free-chat gtx failed: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    public static List<List<Integer>> partitionSubsetIndices(List<Integer> indices, List<String> texts) {
        List<List<Integer>> chunks = new ArrayList<>();
        List<Integer> cur = new ArrayList<>();
        int curLen = 0;
        for (int idx : indices) {
            String s = texts.get(idx);
            if (s == null || s.isBlank()) {
                continue;
            }
            int encLen = urlEncode(s).length() + 3;
            if (!cur.isEmpty() && (cur.size() >= MAX_BATCH_ITEMS || curLen + encLen > MAX_BATCH_QUERY_LEN)) {
                chunks.add(cur);
                cur = new ArrayList<>();
                curLen = 0;
            }
            cur.add(idx);
            curLen += encLen;
        }
        if (!cur.isEmpty()) {
            chunks.add(cur);
        }
        return chunks;
    }

    /** 解析 clients5 返回并提取检测语种：兼容 ["译文1","译文2"] 与 [["译文1","en"], ...] 两种结构。 */
    public static List<Clients5Item> parseClients5Detailed(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        JsonElement root = JsonParser.parseString(body);
        if (!root.isJsonArray()) {
            return null;
        }
        JsonArray arr = root.getAsJsonArray();
        List<Clients5Item> out = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            JsonElement el = arr.get(i);
            if (el == null || el.isJsonNull()) {
                out.add(new Clients5Item("", ""));
            } else if (el.isJsonPrimitive()) {
                out.add(new Clients5Item(el.getAsString(), ""));
            } else if (el.isJsonArray()) {
                JsonArray inner = el.getAsJsonArray();
                String txt = !inner.isEmpty() && inner.get(0).isJsonPrimitive() ? inner.get(0).getAsString() : "";
                String lang = inner.size() >= 2 && inner.get(1).isJsonPrimitive() ? inner.get(1).getAsString() : "";
                out.add(new Clients5Item(txt, lang));
            } else {
                out.add(new Clients5Item("", ""));
            }
        }
        return out;
    }

    /** 兼容旧单测：仅返回译文列表。 */
    public static List<String> parseClients5Response(String body) {
        List<Clients5Item> detailed = parseClients5Detailed(body);
        if (detailed == null) {
            return null;
        }
        List<String> out = new ArrayList<>(detailed.size());
        for (Clients5Item item : detailed) {
            out.add(item.text());
        }
        return out;
    }

    /** 解析 Google GTX 返回：[[["片段1","原文1",...], ...], ...]。 */
    public static String parseGtxResponse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        JsonElement root = JsonParser.parseString(body);
        if (!root.isJsonArray()) {
            return null;
        }
        JsonArray top = root.getAsJsonArray();
        if (top.isEmpty() || !top.get(0).isJsonArray()) {
            return null;
        }
        JsonArray sentences = top.get(0).getAsJsonArray();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sentences.size(); i++) {
            JsonElement item = sentences.get(i);
            if (item != null && item.isJsonArray()) {
                JsonArray seg = item.getAsJsonArray();
                if (!seg.isEmpty() && seg.get(0).isJsonPrimitive()) {
                    sb.append(seg.get(0).getAsString());
                }
            }
        }
        String out = sb.toString().trim();
        return out.isEmpty() ? null : out;
    }

    private static String urlEncode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
