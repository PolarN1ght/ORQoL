package com.linguafranca.core;

import com.linguafranca.Channel;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 按服务器分文件存放的译文缓存。
 * 文件名形如 translations-server-play.example.net.tsv，换服就换文件，互不污染。
 */
public final class TranslationCache implements Closeable {
    private static final Pattern CORRUPT_KEY = Pattern.compile(
            "(?s).*(\\b(cl|bl)[0-9]|[0-9](cl|bl)\\b|(^|\\s)4[a-z]|(^|\\s)[0-9][A-Z][a-z]).*");

    /** 判定条目是否来自用户手动导入或自定义编辑（优先于内置词表）。 */
    public static boolean isUserOverride(String source) {
        if (source == null || source.isEmpty()) {
            return false;
        }
        return "import".equalsIgnoreCase(source)
                || "user".equalsIgnoreCase(source)
                || "custom".equalsIgnoreCase(source)
                || "manual".equalsIgnoreCase(source);
    }
    public record Entry(String text, String source) {
    }

    /** 导入统计明细。 */
    public record ImportReport(int files, int added, int updated, int unchanged, int skipped, int failed, int archived) {
        public int changed() {
            return added + updated;
        }
    }

    private final Path dir;
    private final String prefix;
    private final int capacity;
    private final Supplier<String> scopeSupplier;
    private final Map<String, Entry> map = new ConcurrentHashMap<>();

    private volatile String scope = "";
    private volatile boolean dirty;
    private volatile int loaded;
    private volatile long lastScopeCheck;
    /** 缓存文件异步加载：进服时不在渲染线程读 13MB 文本，避免卡顿。 */
    private final java.util.concurrent.ExecutorService loader =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "lingua-cache-loader");
                thread.setDaemon(true);
                return thread;
            });
    private volatile boolean loading;

    public TranslationCache(Path dir, String prefix, int capacity, Supplier<String> scopeSupplier) {
        this.dir = dir;
        this.prefix = prefix;
        this.capacity = Math.max(100, capacity);
        this.scopeSupplier = scopeSupplier;
        ensureScope();

        Thread flusher = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(10_000L);
                } catch (InterruptedException e) {
                    return;
                }
                flush();
            }
        }, "lingua-cache-flush");
        flusher.setDaemon(true);
        flusher.start();

        // 关游戏时强制落盘：否则最后的译文会丢，下次又要重新请求
        Thread hook = new Thread(() -> {
            try {
                flush();
            } catch (Throwable ignored) {
            }
        }, "lingua-cache-shutdown");
        try {
            Runtime.getRuntime().addShutdownHook(hook);
        } catch (Throwable ignored) {
        }
    }

    private final java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();
    public long revision() { return revision.get(); }

    public String scope() {
        return scope;
    }

    private Path file() {
        return dir.resolve(prefix + "-" + scope + ".tsv");
    }


    private synchronized void ensureScope() {
        String now = scopeSupplier == null ? "global" : scopeSupplier.get();
        if (now == null || now.isBlank()) {
            now = "global";
        }
        lastScopeCheck = System.currentTimeMillis();
        if (now.equals(scope)) {
            return;
        }
        revision.incrementAndGet();
        if (!scope.isEmpty()) {
            flushLocked();
        }
        scope = now;
        map.clear();
        loaded = 0;
        startLoadAsync();
    }

    private static boolean looksCorrupt(String key) {
        return CORRUPT_KEY.matcher(key).matches();
    }

    /** 后台线程读取缓存文件，读完后再合并进 map；渲染线程不再被 IO 阻塞。 */
    private void startLoadAsync() {
        Path target = file();
        String expectedScope = scope;
        if (!Files.exists(target)) {
            loading = false;
            return;
        }
        loading = true;
        loader.submit(() -> {
            java.util.Map<String, Entry> tmp = new java.util.HashMap<>(8192);
            boolean pruned = false;
            if (Files.exists(target)) {
                try (BufferedReader r = Files.newBufferedReader(target, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (line.isBlank()) {
                            continue;
                        }
                        String[] parts = line.split("\t", 3);
                        if (parts.length < 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
                            pruned = true;
                            continue;
                        }
                        if (looksCorrupt(parts[0])) {
                            pruned = true;
                            continue;
                        }
                        String src = (parts.length == 3 && !parts[2].isBlank()) ? parts[2] : "user";
                        tmp.put(parts[0], new Entry(stripCodes(parts[1]), src));
                    }
                } catch (IOException ignored) {
                }
            }
            synchronized (this) {
                if (!scope.equals(expectedScope)) {
                    loading = false;
                    return;
                }
                int added = 0;
                for (java.util.Map.Entry<String, Entry> e : tmp.entrySet()) {
                    if (!map.containsKey(e.getKey())) {
                        map.put(e.getKey(), e.getValue());
                        added++;
                    }
                }
                if (added > 0) revision.incrementAndGet();
                loaded += added;
                if (pruned) {
                    dirty = true;
                }
                loading = false;
            }
        });
    }

    /** 同步从磁盘重新加载当前服务器的本地缓存文件（供“重新加载词表”立即生效手改译文）。 */
    public synchronized int reloadFromDisk() {
        ensureScope();
        Path target = file();
        if (!Files.exists(target)) {
            return map.size();
        }
        java.util.Map<String, Entry> fresh = new java.util.HashMap<>(Math.max(256, map.size()));
        try (BufferedReader r = Files.newBufferedReader(target, StandardCharsets.UTF_8)) {
            String line;
            boolean first = true;
            while ((line = r.readLine()) != null) {
                if (first) {
                    first = false;
                    if (!line.isEmpty() && line.charAt(0) == '\uFEFF') {
                        line = line.substring(1);
                    }
                }
                if (line.isBlank()) {
                    continue;
                }
                String[] parts = line.split("\t", 3);
                if (line.startsWith("#") && (parts.length < 2 || parts[1].indexOf('#') < 0)) {
                    continue;
                }
                if (parts.length < 2 || parts[0].isBlank() || parts[1].isBlank()) {
                    continue;
                }
                String key = parts[0].startsWith("out:")
                        ? "out:" + Normalizer.cacheKey(Normalizer.clean(parts[0].substring(4)))
                        : Normalizer.cacheKey(Normalizer.clean(parts[0]));
                if (key.isEmpty() || looksCorrupt(key)) {
                    continue;
                }
                String zh = sanitize(stripCodes(parts[1].trim())).trim();
                if (zh.isEmpty()) {
                    continue;
                }
                String src = (parts.length == 3 && !parts[2].isBlank()) ? sanitize(parts[2].trim()) : "user";
                fresh.put(key, new Entry(zh, src));
            }
            map.clear();
            map.putAll(fresh);
            loaded = map.size();
            dirty = false;
            loading = false;
        } catch (IOException ignored) {
        }
        revision.incrementAndGet();
        return map.size();
    }

    public Entry get(String key) {
        if (System.currentTimeMillis() - lastScopeCheck > 500L) {
            ensureScope();
        }
        return map.get(key);
    }

    public void put(String key, String text, String source) {
        if (key == null || key.isEmpty() || text == null || text.isEmpty()) {
            return;
        }
        if (System.currentTimeMillis() - lastScopeCheck > 500L) {
            ensureScope();
        }
        String cleaned = stripCodes(text);
        if (cleaned == null || cleaned.isEmpty()) {
            return;
        }
        String safeSource = source == null ? "" : source;
        Entry prev = map.get(key);
        if (prev != null && cleaned.equals(prev.text()) && safeSource.equals(prev.source())) {
            return;
        }
        map.put(key, new Entry(cleaned, safeSource));
        revision.incrementAndGet();
        dirty = true;
        if (map.size() > capacity) {
            int target = capacity * 9 / 10;
            Iterator<String> it = map.keySet().iterator();
            while (it.hasNext() && map.size() > target) {
                it.next();
                it.remove();
            }
        }
    }

    /** 是否为支持的词库文件格式（.tsv / .txt / .csv）。 */
    public static boolean isSupportedDictFile(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            return false;
        }
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".tsv") || name.endsWith(".txt") || name.endsWith(".csv");
    }

    /** 列出文件夹顶层所有待导入的词库文件（不扫描子目录如“已导入/”）。 */
    public static List<Path> listImportableFiles(Path folder) {
        if (folder == null || !Files.isDirectory(folder)) {
            return List.of();
        }
        try (var stream = Files.list(folder)) {
            return stream.filter(TranslationCache::isSupportedDictFile)
                    .sorted()
                    .toList();
        } catch (IOException ignored) {
            return List.of();
        }
    }

    /** 导出当前服务器的词库（UTF-8 TSV，自动跳过私人出站聊天 out:），供其他玩家导入。 */
    public synchronized int exportTo(Path file) {
        try {
            ensureScope();
            flushLocked();
            Files.createDirectories(file.getParent());
            StringBuilder sb = new StringBuilder(Math.max(256, map.size() * 40));
            int exported = 0;
            for (Map.Entry<String, Entry> e : map.entrySet()) {
                if (e.getKey().startsWith("out:")) {
                    continue;
                }
                sb.append(sanitize(e.getKey())).append('\t')
                        .append(sanitize(e.getValue().text())).append('\t')
                        .append(sanitize(e.getValue().source())).append('\n');
                exported++;
            }
            Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
            return exported;
        } catch (Exception e) {
            return -1;
        }
    }

    /** 导入一个文件夹里所有 .tsv/.txt/.csv 词库，返回新增+更新条目数。 */
    public synchronized int importFolder(Path folder) {
        ImportReport report = importFolderDetailed(folder, null);
        return report.failed() > 0 && report.files() == 0 ? -1 : report.changed();
    }

    /** 导入文件夹顶层所有词库文件；若 {@code archiveDir != null}，成功导入的文件会自动归档移入该目录。 */
    public synchronized ImportReport importFolderDetailed(Path folder, Path archiveDir) {
        List<Path> files = listImportableFiles(folder);
        if (files.isEmpty()) {
            return new ImportReport(0, 0, 0, 0, 0, 0, 0);
        }
        return importFilesDetailed(files, archiveDir);
    }

    /** 导入指定的一批词库文件（拖拽导入传 {@code archiveDir = null} 以保留用户原文件）。 */
    public synchronized ImportReport importFilesDetailed(Collection<Path> files, Path archiveDir) {
        ensureScope();
        if (files == null || files.isEmpty()) {
            return new ImportReport(0, 0, 0, 0, 0, 0, 0);
        }
        int okFiles = 0;
        int added = 0;
        int updated = 0;
        int unchanged = 0;
        int skipped = 0;
        int failed = 0;
        int archived = 0;
        for (Path f : files) {
            if (f == null || !Files.isRegularFile(f)) {
                continue;
            }
            try {
                List<String> lines = readLinesAutoCharset(f);
                String lower = f.getFileName().toString().toLowerCase(Locale.ROOT);
                boolean csvMode = lower.endsWith(".csv");
                int fAdded = 0;
                int fUpdated = 0;
                int fUnchanged = 0;
                int fSkipped = 0;
                boolean sawFirstContent = false;
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (i == 0 && !line.isEmpty() && line.charAt(0) == '\uFEFF') {
                        line = line.substring(1);
                    }
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("//")) {
                        continue;
                    }
                    String[] parts = parseDictLine(line, csvMode);
                    if (trimmed.startsWith("#") && (parts == null || parts[1].indexOf('#') < 0)) {
                        continue;
                    }
                    if (!sawFirstContent) {
                        sawFirstContent = true;
                        if (parts != null && isHeaderRow(parts[0], parts[1])) {
                            continue;
                        }
                    }
                    if (parts == null) {
                        fSkipped++;
                        continue;
                    }
                    String key = Normalizer.cacheKey(Normalizer.clean(parts[0]));
                    String zh = sanitize(stripCodes(parts[1].trim())).trim();
                    String src = (parts.length > 2 && parts[2] != null && !parts[2].isBlank())
                            ? sanitize(parts[2].trim()).trim()
                            : "import";
                    if (key.isEmpty() || zh.isEmpty() || looksCorrupt(key)) {
                        fSkipped++;
                        continue;
                    }
                    Entry prev = map.get(key);
                    if (prev == null) {
                        map.put(key, new Entry(zh, src));
                        revision.incrementAndGet();
                        fAdded++;
                    } else if (!zh.equals(prev.text())) {
                        map.put(key, new Entry(zh, src));
                        revision.incrementAndGet();
                        fUpdated++;
                    } else {
                        fUnchanged++;
                    }
                }
                okFiles++;
                added += fAdded;
                updated += fUpdated;
                unchanged += fUnchanged;
                skipped += fSkipped;
                if (archiveDir != null && (fAdded + fUpdated + fUnchanged) > 0) {
                    if (moveToArchive(f, archiveDir)) {
                        archived++;
                    }
                }
            } catch (Exception e) {
                failed++;
            }
        }
        if (added > 0 || updated > 0) {
            dirty = true;
            flushLocked();
        }
        return new ImportReport(okFiles, added, updated, unchanged, skipped, failed, archived);
    }

    /** 导入单个词库文件；同 key 以导入内容为准，返回新增+更新条目数。 */
    public synchronized int importFrom(Path file) {
        if (file == null || !Files.exists(file)) {
            return 0;
        }
        ImportReport r = importFilesDetailed(List.of(file), null);
        return r.failed() > 0 && r.files() == 0 ? -1 : r.changed();
    }

    private static List<String> readLinesAutoCharset(Path file) throws IOException {
        try {
            return Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (MalformedInputException ignored) {
            return Files.readAllLines(file, Charset.forName("GB18030"));
        }
    }

    private static boolean isHeaderRow(String col0, String col1) {
        String a = col0 == null ? "" : col0.trim().toLowerCase(Locale.ROOT);
        String b = col1 == null ? "" : col1.trim().toLowerCase(Locale.ROOT);
        return (a.equals("en") || a.equals("english") || a.equals("source") || a.equals("key") || a.equals("原文") || a.equals("英文"))
                && (b.equals("zh") || b.equals("chinese") || b.equals("zh_cn") || b.equals("target")
                || b.equals("translation") || b.equals("value") || b.equals("译文") || b.equals("中文"));
    }

    static String[] parseDictLine(String line, boolean csvMode) {
        if (line == null || line.isBlank()) {
            return null;
        }
        if (line.indexOf('\t') >= 0) {
            String[] parts = line.split("\t", 3);
            if (parts.length < 2 || parts[0].isBlank() || parts[1].isBlank()) {
                return null;
            }
            return parts;
        }
        if (csvMode) {
            List<String> cols = parseCsvFields(line);
            if (cols.size() < 2 || cols.get(0).isBlank() || cols.get(1).isBlank()) {
                return null;
            }
            return cols.size() >= 3
                    ? new String[]{cols.get(0), cols.get(1), cols.get(2)}
                    : new String[]{cols.get(0), cols.get(1)};
        }
        // .txt 兼容 "英文=中文" 与 "英文|中文"
        int eq = line.indexOf('=');
        if (eq > 0 && eq + 1 < line.length()) {
            String left = line.substring(0, eq).trim();
            String right = line.substring(eq + 1).trim();
            if (!left.isEmpty() && !right.isEmpty()) {
                return new String[]{left, right};
            }
        }
        int bar = line.indexOf('|');
        if (bar > 0 && bar + 1 < line.length()) {
            String left = line.substring(0, bar).trim();
            String right = line.substring(bar + 1).trim();
            if (!left.isEmpty() && !right.isEmpty()) {
                return new String[]{left, right};
            }
        }
        return null;
    }

    private static List<String> parseCsvFields(String line) {
        List<String> out = new ArrayList<>(3);
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        int n = line.length();
        for (int i = 0; i < n; i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cur.append(c);
                }
            } else if (c == '"' && cur.isEmpty()) {
                inQuotes = true;
            } else if (c == ',' && out.size() < 2) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }

    private static boolean moveToArchive(Path file, Path archiveDir) {
        try {
            Files.createDirectories(archiveDir);
            String name = file.getFileName().toString();
            Path dst = archiveDir.resolve(name);
            if (Files.exists(dst)) {
                int dot = name.lastIndexOf('.');
                String stem = dot > 0 ? name.substring(0, dot) : name;
                String ext = dot > 0 ? name.substring(dot) : "";
                int seq = 2;
                while (Files.exists(dst)) {
                    dst = archiveDir.resolve(stem + "-" + seq + ext);
                    seq++;
                }
            }
            Files.move(file, dst);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    public int size() {
        return map.size();
    }

    public int loaded() {
        return loaded;
    }

    @Override
    public void close() {
        try {
            loader.shutdownNow();
        } catch (Throwable ignored) {
        }
        flush();
    }

    public void flush() {
        ensureScope();
        flushLocked();
    }

    private synchronized void flushLocked() {
        if (loading) {
            return;
        }
        if (!dirty || scope.isEmpty()) {
            return;
        }
        try {
            Files.createDirectories(dir);
            if (dirty) {
                Path target = file();
                Path tmp = dir.resolve(target.getFileName() + ".tmp");
                try (BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                    for (Map.Entry<String, Entry> e : map.entrySet()) {
                        w.write(sanitize(e.getKey()));
                        w.write('\t');
                        w.write(sanitize(e.getValue().text()));
                        w.write('\t');
                        w.write(sanitize(e.getValue().source()));
                        w.write('\n');
                    }
                }
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                dirty = false;
            }
        } catch (IOException ignored) {
        }
    }

    private static String sanitize(String s) {
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /** 去掉 § 颜色代码：缓存里历史遗留的、模型返回的、导入的都清理一遍。 */
    private static String stripCodes(String s) {
        if (s == null || s.indexOf('\u00a7') < 0) {
            return s;
        }
        return net.minecraft.ChatFormatting.stripFormatting(s);
    }
}
