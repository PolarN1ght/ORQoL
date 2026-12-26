package com.orqol.lang;

import com.google.gson.JsonParser;
import com.linguafranca.core.TermFix;
import com.orqol.config.OrqolConfig;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Anonymous GET only. Call on a worker, never on the render thread. */
public final class MyMemory {
    static final String ENDPOINT = "https://api.mymemory.translated.net/get";
    private static final MyMemory LIVE = new MyMemory(ENDPOINT);
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)https?://|www\\.|\\S+@\\S+|\\bsk-[\\w-]{10,}|\\b(?:password|api[_ ]?key|bearer)\\b|[\\r\\n\\p{Cc}]");
    private static final Pattern STACK = Pattern.compile("(?i)\\bstacks?\\b");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{+\\d+}+|%[ds]|§.");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");
    private static final Pattern LATIN = Pattern.compile("[A-Za-z]");
    private static class Client {
        static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    private final String endpoint;
    private final Semaphore lane = new Semaphore(1, true);
    private final Map<String,String> recent = new LinkedHashMap<>();
    private long next, window, blocked;
    private int used;
    private volatile String error = "";

    MyMemory(String endpoint) { this.endpoint = endpoint; }

    public static boolean active() {
        var c = OrqolConfig.get();
        return c.translationEnabled() && c.selectedMode() == OrqolConfig.TranslationMode.FREE
                && c.freeService == FreeService.MYMEMORY;
    }

    public static String translate(String text, boolean toEnglish) {
        return LIVE.fetch(text, toEnglish, false);
    }

    public static Map<String,String> batch(List<String> lines) {
        Map<String,String> result = new LinkedHashMap<>();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        for (String line : new LinkedHashSet<>(lines)) {
            if (!active() || System.nanoTime() >= end) break;
            String value = translate(line, false);
            if (value != null) result.put(line, value);
        }
        return result;
    }

    public static String test() {
        long start = System.nanoTime();
        String result = LIVE.fetch("Diamond sword", false, true);
        if (result == null) return LIVE.error.isEmpty() ? "服务忙，请稍后再试" : LIVE.error;
        return "测试译文 · " + result + " · " + (System.nanoTime()-start)/1_000_000 + " ms";
    }

    static boolean eligible(String s) {
        return s != null && !s.isBlank() && !s.stripLeading().startsWith("/")
                && s.getBytes(StandardCharsets.UTF_8).length <= 500 && !SENSITIVE.matcher(s).find();
    }

    private static List<String> tokens(String s) {
        return PLACEHOLDER.matcher(s).results().map(m -> m.group()).sorted().toList();
    }

    static String clean(String original, String value, boolean toEnglish) {
        String out = value.strip().replace("&#39;", "'").replace("&quot;", "\"").replace("&amp;", "&");
        if (out.isBlank() || out.equalsIgnoreCase(original) || out.startsWith("/") || out.length() > 512
                || SENSITIVE.matcher(out).find() || !tokens(original).equals(tokens(out))
                || out.toUpperCase(Locale.ROOT).contains("MYMEMORY WARNING")) return null;
        if (toEnglish) return LATIN.matcher(out).find() && !HAN.matcher(out).find() && out.length() <= 256 ? out : null;
        if (!HAN.matcher(out).find()) return null;
        if (STACK.matcher(original).find()) out = out.replace("一摞", "一组").replace("一叠", "一组");
        return TermFix.apply(out);
    }

    private String quota(long now) {
        blocked = now + Duration.ofHours(1).toMillis();
        error = "免费额度已用完或请求受限，请稍后再试";
        return null;
    }

    String fetch(String raw, boolean toEnglish, boolean test) {
        if (!eligible(raw) || (!test && !active())) return null;
        String s = raw.strip();
        String pair = toEnglish ? "zh-CN%7Cen" : "en%7Czh-CN";
        String id = pair + ":" + s;
        boolean acquired = false;
        try {
            acquired = lane.tryAcquire(2500, TimeUnit.MILLISECONDS);
            if (!acquired) return null;
            if (!test && recent.containsKey(id)) return recent.get(id);
            long now = System.currentTimeMillis();
            if (now < blocked) return null;
            if (now - window >= Duration.ofDays(1).toMillis()) { window = now; used = 0; }
            int length = s.codePointCount(0, s.length());
            if (used + length > 5000) return quota(now);
            if (now < next) Thread.sleep(Math.min(300, next-now));
            if (OrqolConfig.get().safeMode || (!test && !active())) return null;
            next = System.currentTimeMillis()+300;
            used += length;
            URI uri = URI.create(endpoint + "?langpair=" + pair + "&q=" + URLEncoder.encode(s, StandardCharsets.UTF_8));
            var req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6)).GET().build();
            var res = Client.HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() == 429) return quota(now);
            if (res.statusCode() != 200) throw new IllegalStateException();
            var root = JsonParser.parseString(res.body()).getAsJsonObject();
            int status = root.get("responseStatus").getAsInt();
            if (status == 429 || (root.has("quotaFinished") && root.get("quotaFinished").getAsBoolean()))
                return quota(now);
            if (status != 200) throw new IllegalStateException();
            String value = root.getAsJsonObject("responseData").get("translatedText").getAsString();
            String out = clean(s, value, toEnglish);
            if (out == null) { error = "未获得有效译文"; return null; }
            if (!test && !active()) return null;
            if (recent.size() >= 512) recent.remove(recent.keySet().iterator().next());
            recent.put(id, out);
            error = "";
            return out;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ex) {
            // URLs contain the original text. Never log them or raw exceptions.
            error = "MyMemory 暂时不可用，请稍后重试";
            blocked = System.currentTimeMillis() + 30_000;
            return null;
        } finally {
            if (acquired) lane.release();
        }
    }
}
