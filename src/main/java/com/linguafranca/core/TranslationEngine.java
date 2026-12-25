package com.linguafranca.core;

import com.linguafranca.Channel;

import java.io.Closeable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 翻译主流程：先本地（缓存 / 词表），兜不住才走机器翻译。
 * 渲染线程只调 lookupOnly / quickWithEnqueue，网络请求全部在后台线程。
 */
public final class TranslationEngine implements Closeable {
    public enum Source { CACHE, GLOSSARY, MACHINE, NONE }

    /** pending=true 表示"这次没有，后台已经在翻了"。 */
    public record Result(String original, String text, Source source, long millis, boolean pending) {
    }

    private static final Pattern NUMBERS = Normalizer.NUMBERS;

    private final Glossary glossary;
    private volatile Glossary serverGlossary;
    /**
     * 随 jar 携带的 LF 本机缓存种子：只作为旧机翻的最后兜底层。
     * 它排在磁盘缓存之后、AI 之前，永远不会覆盖 glossary 里的定稿词条。
     */
    private volatile Glossary seedGlossary;

    public Glossary glossary() {
        return glossary;
    }

    public void setServerGlossary(Glossary g) {
        this.serverGlossary = g;
    }

    public void setSeedGlossary(Glossary g) {
        this.seedGlossary = g;
    }
    private final TranslationCache cache;
    private final Backend backend;
    private final double glossaryThreshold;
    private final ExecutorService pool;
    /** 内容预取车道：物品名/Lore/成就等大批量预取。 */
    private final ExecutorService contentPool;
    /** 批量车道：聊天/UI 合并请求。 */
    private final ExecutorService batchPool;
    /** 悬停提示车道：单条、要求快。 */
    private final ExecutorService tooltipPool;
    /** HUD 车道：记分板/Tab/Boss 条等，可容忍延迟。 */
    private final ExecutorService hudPool;
    /** 世界车道：木牌/浮空字/实体名。 */
    private final ExecutorService worldPool;
    /** 调用方线程指定的车道。 */
    private final ThreadLocal<ExecutorService> threadLane = new ThreadLocal<>();
    /** 同时在途请求上限：防止极端情况（大量新文本）把内存和队列堆爆。 */
    private static final int MAX_INFLIGHT = 400;
    private final ConcurrentHashMap<String, CompletableFuture<Result>> inflight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> failedUntil = new ConcurrentHashMap<>();
    private final Set<String> batchInflight = ConcurrentHashMap.newKeySet();

    private final AtomicLong lookups = new AtomicLong();
    private final AtomicLong cacheHits = new AtomicLong();
    private final AtomicLong glossaryHits = new AtomicLong();
    private final AtomicLong machineHits = new AtomicLong();
    private final AtomicLong pendingCount = new AtomicLong();

    public TranslationEngine(Glossary glossary, TranslationCache cache, Backend backend, double glossaryThreshold) {
        this.glossary = glossary;
        this.cache = cache;
        this.backend = backend;
        this.glossaryThreshold = glossaryThreshold;
        this.pool = Executors.newFixedThreadPool(3, r -> {
            Thread t = new Thread(r, "lingua-main-worker");
            t.setDaemon(true);
            return t;
        });
        this.contentPool = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "lingua-content-worker");
            t.setDaemon(true);
            return t;
        });
        this.batchPool = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "lingua-batch-worker");
            t.setDaemon(true);
            return t;
        });
        this.tooltipPool = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "lingua-tooltip-worker");
            t.setDaemon(true);
            return t;
        });
        this.hudPool = Executors.newFixedThreadPool(1, r -> {
            Thread t = new Thread(r, "lingua-hud-worker");
            t.setDaemon(true);
            return t;
        });
        this.worldPool = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "lingua-world-worker");
            t.setDaemon(true);
            return t;
        });
    }


    /** 只查本地，绝不阻塞；给渲染线程用。 */
    public Result lookupOnly(String raw) {
        return lookupOnly(raw, Channel.UNKNOWN);
    }

    /**
     * 带来源通道的查词。通道不参与翻译决策，只写入 provenance 旁路文件，
     * 供“只把界面/物品文本合入本体”筛选。
     */
    public Result lookupOnly(String raw, Channel channel) {
        Result result = lookupOnly0(raw, channel);
        return result;
    }

    private Result lookupOnly0(String raw, Channel channel) {
        long t0 = System.nanoTime();
        String clean = Normalizer.clean(raw);
        if (com.orqol.lang.OriginalLabels.keep(raw)
                || !clean.equals(raw) && com.orqol.lang.OriginalLabels.keep(clean)) {
            return new Result(clean, raw, Source.GLOSSARY, millis(t0), false);
        }
        lookups.incrementAndGet();
        if (clean.isEmpty() || !Normalizer.hasLatinLetter(clean)) {
            return new Result(raw, null, Source.NONE, millis(t0), false);
        }
        String key = Normalizer.cacheKey(clean);

        // 1. 用户手动导入或本地自定义覆盖（import/user/custom/manual）优先级最高，零 token
        TranslationCache.Entry hit = cache.get(key);
        if (hit != null && TranslationCache.isUserOverride(hit.source())) {
            cacheHits.incrementAndGet();
            return new Result(clean, TermFix.apply(hit.text()), Source.CACHE, millis(t0), false);
        }

        // 2. 内置与分服词表优先于旧机翻缓存，更新词表即可纠正历史机翻
        String templateKey = null;
        Glossary scoped = serverGlossary;
        if (scoped != null) {
            String serverWhole = scoped.exactKey(key);
            if (serverWhole != null) {
                glossaryHits.incrementAndGet();
                return new Result(clean, serverWhole, Source.GLOSSARY, millis(t0), false);
            }
            templateKey = Normalizer.templateFromKey(key);
            if (!templateKey.equals(key)) {
                String serverTpl = scoped.exactKey(templateKey);
                if (serverTpl != null) {
                    String filled = fill(serverTpl, clean);
                    glossaryHits.incrementAndGet();
                    return new Result(clean, filled, Source.GLOSSARY, millis(t0), false);
                }
            }
            Glossary.Composition serverComposed = scoped.compose(clean);
            if (serverComposed.coverage() >= glossaryThreshold) {
                glossaryHits.incrementAndGet();
                return new Result(clean, serverComposed.text(), Source.GLOSSARY, millis(t0), false);
            }
        }

        // Resolve an already localized name as one slot before word-by-word composition.
        String formula = com.orqol.lang.PackText.namedFormula(raw, glossary::exact);
        if (formula != null) {
            glossaryHits.incrementAndGet();
            return new Result(clean, formula, Source.GLOSSARY, millis(t0), false);
        }
        String whole = glossary.exactKey(key);
        if (whole != null) {
            glossaryHits.incrementAndGet();
            return new Result(clean, whole, Source.GLOSSARY, millis(t0), false);
        }

        if (com.orqol.lang.Lang.hasOrBitVariant(clean)) {
            // The component translator handles text on either side of the brand.
            return new Result(clean, null, Source.NONE, millis(t0), false);
        }
        if (templateKey == null) templateKey = Normalizer.templateFromKey(key);
        // Full numeric templates carry the roles of the numbers. Word composition loses them.
        if (!templateKey.equals(key)) {
            String glossaryTpl = glossary.exactKey(templateKey);
            if (glossaryTpl != null) {
                glossaryHits.incrementAndGet();
                return new Result(clean, TermFix.apply(fill(glossaryTpl, clean)),
                        Source.GLOSSARY, millis(t0), false);
            }
        }

        Glossary.Composition composed = glossary.compose(clean);
        if (composed.coverage() >= glossaryThreshold) {
            glossaryHits.incrementAndGet();
            return new Result(clean, composed.text(), Source.GLOSSARY, millis(t0), false);
        }

        // 3. 本地持久缓存（含历史机翻与导入的社区词库），命中即零 token
        if (hit != null) {
            cacheHits.incrementAndGet();
            return new Result(clean, TermFix.apply(hit.text()), Source.CACHE, millis(t0), false);
        }

        // 3.5 随 jar 携带的 LF 缓存种子：磁盘缓存没有时才用，永不覆盖上面的词表。
        Glossary seed = seedGlossary;
        if (seed != null) {
            String seedWhole = seed.exactKey(key);
            if (seedWhole != null) {
                cacheHits.incrementAndGet();
                return new Result(clean, TermFix.apply(seedWhole), Source.CACHE, millis(t0), false);
            }
            if (!templateKey.equals(key)) {
                String seedTpl = seed.exactKey(templateKey);
                if (seedTpl != null) {
                    cacheHits.incrementAndGet();
                    return new Result(clean, TermFix.apply(fill(seedTpl, clean)), Source.CACHE, millis(t0), false);
                }
            }
        }

        Long backoff = failedUntil.get(key);
        if (backoff != null) {
            if (System.currentTimeMillis() < backoff) {
                return new Result(clean, null, Source.NONE, millis(t0), false);
            }
            failedUntil.remove(key);
        }

        // 4. 数字模板复用（如 "You earned 250 Coins" 复用 "You earned # Coins"），零 token
        if (!templateKey.equals(key)) {
            TranslationCache.Entry tpl = cache.get(templateKey);
            if (tpl != null) {
                String filled = TermFix.apply(fill(tpl.text(), clean));
                cache.put(key, filled, "template");
                cacheHits.incrementAndGet();
                return new Result(clean, filled, Source.CACHE, millis(t0), false);
            }
        }

        pendingCount.incrementAndGet();
        return new Result(clean, null, Source.NONE, millis(t0), backend != null);
    }


    /** 需要时自动排队机器翻译；同一个句子只会发一次请求。 */
    public CompletableFuture<Result> translate(String raw) {
        return translate(raw, Channel.UNKNOWN);
    }

    public CompletableFuture<Result> translate(String raw, Channel channel) {
        return translateFrom(lookupOnly(raw, channel));
    }

    /** 只要结果、不关心 future：命中直接返回，未命中顺手排队（不重复做词表匹配）。 */
    public Result quickWithEnqueue(String raw) {
        return quickWithEnqueue(raw, Channel.UNKNOWN);
    }

    public Result quickWithEnqueue(String raw, Channel channel) {
        Result quick = lookupOnly(raw, channel);
        if (quick.pending() && inflight.size() < MAX_INFLIGHT) {
            String key = Normalizer.cacheKey(quick.original());
            CompletableFuture<Result> created = new CompletableFuture<>();
            if (inflight.putIfAbsent(key, created) == null) {
                submitWorker(quick, key, created);
            }
        }
        return quick;
    }

    private CompletableFuture<Result> translateFrom(Result quick) {
        if (!quick.pending()) {
            return CompletableFuture.completedFuture(quick);
        }
        if (inflight.size() >= MAX_INFLIGHT) {
            // 队列已满：本次先返回“待翻译”，不继续堆积
            return CompletableFuture.completedFuture(quick);
        }
        String key = Normalizer.cacheKey(quick.original());
        CompletableFuture<Result> created = new CompletableFuture<>();
        CompletableFuture<Result> existing = inflight.putIfAbsent(key, created);
        if (existing != null) {
            return existing;
        }
        submitWorker(quick, key, created);
        return created;
    }

    /** 汉化总开关（= 聊天实时翻译开关）：关闭时不得再发任何 AI 请求。 */
    private static boolean aiAllowed() {
        try {
            var cfg = com.orqol.config.OrqolConfig.get();
            return cfg != null && cfg.langEnabled && cfg.onlineTranslation();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void clearApiBackoff() {
        failedUntil.clear();
    }

    private void submitWorker(Result quick, String key, CompletableFuture<Result> created) {
        if (!aiAllowed()) {
            created.complete(new Result(quick.original(), null, Source.NONE, 0L, false));
            inflight.remove(key, created);
            return;
        }
        long t0 = System.nanoTime();
        ExecutorService lane = threadLane.get();
        if (lane == null) {
            lane = pool;
        }
        final ExecutorService target = lane;
        target.submit(() -> {
            try {
                String machine = backend.translate(key);
                if (machine == null) {
                    failedUntil.put(key, System.currentTimeMillis() + 60_000L);
                    created.complete(new Result(quick.original(), null, Source.NONE, millis(t0), false));
                    return;
                }
                failedUntil.remove(key);
                cache.put(key, machine, backend.id());
                saveTemplateIfAligned(key, machine, backend.id());
                machineHits.incrementAndGet();
                created.complete(new Result(quick.original(), machine, Source.MACHINE, millis(t0), false));
            } catch (Exception e) {
                created.complete(new Result(quick.original(), null, Source.NONE, millis(t0), false));
            } finally {
                inflight.remove(key, created);
            }
        });
    }

    /**
     * 预取：打开容器时把一屏物品的文本一次性排队。
     * 能本地命中的直接跳过，剩下的去重并合并成一次批量请求（不重复消耗 token）。
     */
    public void prefetch(Collection<String> raws) {
        submitBatchUnique(raws);
    }

    /** 悬停整块提示：合并成一次批量请求（去重、限流，避免在途泄漏与重复请求）。 */
    public void translateAll(Collection<String> raws) {
        submitBatchUnique(raws);
    }

    private void submitBatchUnique(Collection<String> raws) {
        if (!aiAllowed() || backend == null || raws == null || raws.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        List<String> batch = new ArrayList<>();
        List<String> claimedKeys = new ArrayList<>();
        for (String raw : raws) {
            if (batch.size() >= 300) {
                break;
            }
            String clean = Normalizer.clean(raw);
            if (clean.isEmpty() || !Normalizer.hasLatinLetter(clean) || Normalizer.isMostlyCjk(clean)) {
                continue;
            }
            Result quick = lookupOnly(clean);
            if (quick.text() != null || !quick.pending()) {
                continue;
            }
            String key = Normalizer.cacheKey(clean);
            Long until = failedUntil.get(key);
            if (until != null && now < until) {
                continue;
            }
            if (inflight.containsKey(key)) {
                continue;
            }
            if (batchInflight.add(key)) {
                claimedKeys.add(key);
                batch.add(clean);
            }
        }
        if (batch.isEmpty()) {
            return;
        }
        contentPool.submit(() -> {
            try {
                Map<String, String> done = backend.translateBatch(batch);
                if (done != null) {
                    for (Map.Entry<String, String> e : done.entrySet()) {
                        String val = e.getValue();
                        if (val != null && !val.isBlank()) {
                            String k = Normalizer.cacheKey(e.getKey());
                            cache.put(k, val, backend.id());
                            saveTemplateIfAligned(k, val, backend.id());
                            machineHits.incrementAndGet();
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                batchInflight.removeAll(claimedKeys);
            }
        });
    }

    /** 一批文本一起翻（如聊天批量）：先走本地词表/缓存/模板，仅把真正未命中的合并成一次请求。 */
    public CompletableFuture<java.util.Map<String, String>> translateMany(java.util.List<String> raws) {
        java.util.Map<String, String> done = new java.util.LinkedHashMap<>();
        java.util.Map<String, String> missesByKey = new java.util.LinkedHashMap<>();
        long now = System.currentTimeMillis();
        for (String raw : raws) {
            String clean = Normalizer.clean(raw);
            if (clean.isEmpty() || !Normalizer.hasLatinLetter(clean) || Normalizer.isMostlyCjk(clean)) {
                continue;
            }
            Result quick = lookupOnly(clean);
            if (quick.text() != null) {
                done.put(raw, quick.text());
                continue;
            }
            String key = Normalizer.cacheKey(clean);
            Long until = failedUntil.get(key);
            if (until != null && now < until) {
                continue;
            }
            missesByKey.putIfAbsent(key, clean);
        }
        // 聊天关闭 AI 时只走词表/缓存：未命中的不送后端。
        if (missesByKey.isEmpty() || backend == null || !aiAllowed()) {
            return CompletableFuture.completedFuture(done);
        }
        java.util.List<String> batch = new java.util.ArrayList<>(missesByKey.values());
        return CompletableFuture.supplyAsync(() -> {
            java.util.Map<String, String> out = new java.util.LinkedHashMap<>(done);
            try {
                java.util.Map<String, String> translated = backend.translateBatch(batch);
                if (translated != null) {
                    for (java.util.Map.Entry<String, String> e : translated.entrySet()) {
                        String val = e.getValue();
                        if (val != null && !val.isBlank()) {
                            String k = Normalizer.cacheKey(e.getKey());
                            cache.put(k, val, backend.id());
                            machineHits.incrementAndGet();
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            for (String raw : raws) {
                if (out.containsKey(raw)) {
                    continue;
                }
                TranslationCache.Entry hit = cache.get(Normalizer.cacheKey(Normalizer.clean(raw)));
                if (hit != null) {
                    out.put(raw, TermFix.apply(hit.text()));
                }
            }
            return out;
        }, batchPool);
    }

    /** 让当前线程的翻译请求走指定车道（对话等模块使用）。 */
    public java.util.concurrent.ExecutorService currentLane() {
        return threadLane.get();
    }

    public void setThreadLane(java.util.concurrent.ExecutorService lane) {
        if (lane == null) {
            threadLane.remove();
        } else {
            threadLane.set(lane);
        }
    }

    public ExecutorService tooltipLane() {
        return tooltipPool;
    }

    public ExecutorService hudLane() {
        return hudPool;
    }

    public ExecutorService worldLane() {
        return worldPool;
    }

    /** 各车道排队情况，调试用。 */
    public String laneMetrics() {
        return "mainQ=" + queueOf(pool)
                + " contentQ=" + queueOf(contentPool)
                + " batchQ=" + queueOf(batchPool)
                + " tooltipQ=" + queueOf(tooltipPool)
                + " hudQ=" + queueOf(hudPool)
                + " worldQ=" + queueOf(worldPool)
                + " pending=" + pendingCount.get();
    }

    private static int queueOf(ExecutorService executor) {
        if (executor instanceof java.util.concurrent.ThreadPoolExecutor tpe) {
            return tpe.getQueue().size();
        }
        return -1;
    }

    public String cachedOutbound(String chinese) {
        TranslationCache.Entry hit = cache.get("out:" + Normalizer.cacheKey(chinese));
        return hit == null ? null : hit.text();
    }

    /** 中文 -> 英文，给发送聊天用。 */
    public CompletableFuture<String> translateOutbound(String chinese) {
        String cached = cachedOutbound(chinese);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        if (backend == null || !aiAllowed()) {
            return CompletableFuture.completedFuture(null);
        }
        String key = "out:" + Normalizer.cacheKey(chinese);
        return CompletableFuture.supplyAsync(() -> {
            try {
                String en = backend.translateToEnglish(chinese);
                if (en != null && !en.isBlank()) {
                    cache.put(key, en, "outbound");
                }
                return en;
            } catch (Exception e) {
                return null;
            }
        }, pool);
    }

    public Result translateBlocking(String raw, long timeoutMs) {
        try {
            return translate(raw).get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException | InterruptedException e) {
            return lookupOnly(raw);
        }
    }

    public Stats stats() {
        return new Stats(lookups.get(), cacheHits.get(), glossaryHits.get(), machineHits.get(),
                pendingCount.get(), cache.size(), cache.loaded());
    }

    public record Stats(long lookups, long cacheHits, long glossaryHits, long machineHits,
                        long pending, int cacheSize, int cacheOnDisk) {
        public double hitRate() {
            return lookups == 0 ? 0 : (double) (cacheHits + glossaryHits) / lookups;
        }
    }

    /** 仅当原文与译文的数字个数一致（1~3 个）时写入 # 模板，避免错位污染。 */
    private void saveTemplateIfAligned(String key, String translated, String source) {
        String tplKey = Normalizer.templateKey(key);
        if (tplKey.equals(key)) {
            return;
        }
        int srcNums = countNumbers(key);
        if (srcNums >= 1 && srcNums <= 3 && srcNums == countNumbers(translated)) {
            cache.put(tplKey, asTemplate(translated), source);
        }
    }

    private static int countNumbers(String text) {
        int count = 0;
        Matcher m = NUMBERS.matcher(text);
        while (m.find()) {
            count++;
        }
        return count;
    }

    private static String asTemplate(String text) {
        return NUMBERS.matcher(text).replaceAll("#");
    }

    private static String fill(String template, String source) {
        List<String> numbers = new ArrayList<>();
        Matcher m = NUMBERS.matcher(source);
        while (m.find()) {
            numbers.add(m.group());
        }
        if (numbers.isEmpty()) {
            return template;
        }
        StringBuilder sb = new StringBuilder(template.length() + 8);
        int idx = 0;
        for (int i = 0; i < template.length(); i++) {
            char c = template.charAt(i);
            if (c == '#' && idx < numbers.size()) {
                sb.append(numbers.get(idx++));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static long millis(long t0) {
        return (System.nanoTime() - t0) / 1_000_000L;
    }

    @Override
    public void close() {
        pool.shutdown();
        contentPool.shutdown();
        batchPool.shutdown();
        tooltipPool.shutdown();
        hudPool.shutdown();
        worldPool.shutdown();
        cache.flush();
    }
}
