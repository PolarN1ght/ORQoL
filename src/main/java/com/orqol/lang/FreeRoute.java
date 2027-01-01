package com.orqol.lang;

import com.linguafranca.NameGuard;
import com.linguafranca.core.MarkupGuard;
import com.linguafranca.free.*;
import com.orqol.config.OrqolConfig;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.stream.IntStream;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** LF transports on the translation workers. Only the selected OR+ fallback sees its own key. */
public final class FreeRoute {
    private final BingMtTransport bing;
    private final GoogleMtTransport google;
    private final Semaphore lanes = new Semaphore(3, true);
    private static final class Live {
        static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("OR+/LF");
        static final FreeRoute ROUTE = new FreeRoute(new BingWebClient(HTTP, LOG), new GoogleMtClient(HTTP, LOG));
    }

    FreeRoute(BingMtTransport bing, GoogleMtTransport google) {
        this.bing = bing;
        this.google = google;
    }

    public static boolean active() {
        var cfg = OrqolConfig.get();
        return cfg.selectedMode() == OrqolConfig.TranslationMode.FREE && cfg.onlineTranslation();
    }

    @FunctionalInterface public interface Fallback<T,R> { R apply(T input) throws Exception; }

    public static String single(String raw, boolean outbound, Fallback<String,String> backup) throws Exception {
        if (!active()) return backup.apply(raw);
        return batch(List.of(raw), outbound, missing -> {
            String text = missing.getFirst();
            String result = backup.apply(text);
            return result == null ? Map.of() : Map.of(text, result);
        }).get(raw);
    }

    public static Map<String,String> batch(List<String> lines, boolean outbound,
            Fallback<List<String>, Map<String,String>> backup) throws Exception {
        if (!active()) return backup.apply(lines);
        var choice = OrqolConfig.get().freeService;
        return Live.ROUTE.run(lines, outbound, () -> active() && choice == OrqolConfig.get().freeService, backup);
    }

    /** Workers re-check mode between transports. Results for stale choices are discarded. */
    Map<String,String> run(List<String> lines, boolean outbound, BooleanSupplier allowed,
            Fallback<List<String>, Map<String,String>> backup) throws Exception {
        // Never renumber caller-owned placeholders. The engine already masks player chat and books.
        Map<String,NameGuard.Masked> prepared = new LinkedHashMap<>();
        Map<String,String> local = new LinkedHashMap<>();
        for (String line : lines) {
            if (!MyMemory.eligible(line) || NameGuard.isInternalOutput(line)
                    || line.contains("<") || line.contains(">") || prepared.containsKey(line)) continue;
            var names = line.contains("{{") ? new NameGuard.Masked(line, List.of()) : NameGuard.mask(line);
            if (NameGuard.isOnlyPlaceholders(names.text())) continue;
            var masked = line.contains("{{") ? names : FreeTerms.lock(names, outbound);
            if (masked != names && NameGuard.isOnlyPlaceholders(masked.text()))
                local.put(line, masked.restore(masked.text()));
            else prepared.put(line, masked);
        }
        var eligible = new LinkedHashSet<String>();
        for (var masked : prepared.values()) eligible.add(masked.text());
        var result = new LinkedHashMap<String,String>();
        if (!allowed.getAsBoolean()) return Map.of();
        if (eligible.isEmpty() || !lanes.tryAcquire(2, java.util.concurrent.TimeUnit.SECONDS)) return local;
        try {
            var all = new ArrayList<>(eligible);
            long until = System.nanoTime() + 10_000_000_000L;
            var indexes = IntStream.range(0, all.size()).boxed().toList();
            for (var chunk : GoogleMtClient.partitionSubsetIndices(indexes, all)) {
                if (System.nanoTime() >= until) break;
                var todo = new ArrayList<>(chunk.stream().map(all::get).toList());
                for (int step = 0; step < 3 && !todo.isEmpty() && System.nanoTime() < until; step++) {
                    if (!allowed.getAsBoolean() || Thread.currentThread().isInterrupted()) return Map.of();
                    var input = todo.stream().map(s -> s.replace("&", "&amp;")).toList();
                    try {
                        if (step == 0 && bing.isAvailable()) {
                            var rows = bing.tryBatch(input, outbound ? "zh-Hans" : "en", outbound ? "en" : "zh-Hans");
                            if (rows != null && rows.size() == todo.size())
                                for (int j=0;j<todo.size();j++) accept(result, todo.get(j), rows.get(j), outbound, "");
                        } else if (step == 1 && google.isClients5Available()) {
                            var rows = google.requestClients5Batch(todo, outbound ? "zh-CN" : "en", outbound ? "en" : "zh-CN", false);
                            if (rows == null || rows.size() != todo.size()) google.markClients5Cooldown();
                            else for (int j=0;j<todo.size();j++) {
                                var item = rows.get(j);
                                if (item != null) accept(result, todo.get(j), item.text(), outbound, item.detectedLang());
                            }
                        } else if (step == 2 && google.isGtxAvailable()) {
                            for (String key : todo) {
                                if (!allowed.getAsBoolean() || System.nanoTime() >= until) break;
                                String value = google.requestGtxSingle(key, outbound ? "zh-CN" : "en", outbound ? "en" : "zh-CN");
                                if (value == null) { google.markGtxCooldown(); break; }
                                accept(result, key, value, outbound, "");
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // Keep the valid rows. HTTP exceptions may contain query text, never log them.
                    }
                    todo.removeAll(result.keySet());
                }
            }
            eligible.removeAll(result.keySet());
            if (!eligible.isEmpty() && allowed.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
                try {
                    var other = backup.apply(List.copyOf(eligible));
                    if (other != null) for (String key : eligible) accept(result, key, other.get(key), outbound, "");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw ex;
                } catch (Exception ex) {
                    if (result.isEmpty() && local.isEmpty()) throw ex;
                }
            }
            if (!allowed.getAsBoolean()) return Map.of();
            Map<String,String> restored = new LinkedHashMap<>(local);
            prepared.forEach((original, masked) -> {
                String translated = result.get(masked.text());
                if (translated != null) restored.put(original, masked.restore(translated));
            });
            return restored;
        } finally {
            lanes.release();
        }
    }

    private static void accept(Map<String,String> result, String key, String value, boolean en, String lang) {
        if (value == null || value.isBlank() || value.indexOf('<')>=0 || value.indexOf('>')>=0
                || MarkupGuard.hasLeakedMarkup(value, false)) return;
        String clean = FreeQualityGuard.repairPlaceholders(key, value);
        if (!en) {
            if (FreeQualityGuard.isRepetitionHallucination(key, clean)
                    || FreeQualityGuard.isPhoneticGibberish(key, clean, lang == null ? "" : lang)) return;
            clean = FreeQualityGuard.repairMisscaledKUnits(key, clean);
        }
        String good = MyMemory.clean(key, clean, en);
        if (good != null) result.put(key, en ? good : com.linguafranca.core.TermFix.game(key, good));
    }

    /** Explicit settings test uses only a synthetic sample, never player data. */
    public static String test(Supplier<String> fallbackTest) {
        try {
            String key = "Diamond sword";
            var out = Live.ROUTE.run(List.of(key), false, () -> !OrqolConfig.get().safeMode, missing -> Map.of());
            if (out.containsKey(key)) return "测试译文 · LF · " + out.get(key);
            if (OrqolConfig.get().safeMode) return "安全模式下无法联网测试";
            return "LF 暂不可用 · " + fallbackTest.get();
        } catch (Exception e) {
            return "测试失败，请检查网络";
        }
    }
}
