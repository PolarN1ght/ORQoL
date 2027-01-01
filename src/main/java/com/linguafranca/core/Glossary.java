package com.linguafranca.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 本地术语表：英文 -> 中文，最长短语优先（线程安全，支持后台热重载）。 */
public final class Glossary {
    public record Composition(String text, double coverage) {
    }

    private final Map<String, String> map = new ConcurrentHashMap<>();
    // For each leading word, only the lengths of phrases actually present are candidates.
    // Values are immutable, longest last. No player input is retained in this index.
    private final Map<String, int[]> phraseLengths = new ConcurrentHashMap<>();

    public static Glossary create() {
        return new Glossary();
    }

    /** 从 mod 内置资源加载（jar 内的 assets/mzkf/vanilla-zh.tsv）。 */
    public void loadResource(String resource) throws IOException {
        try (InputStream in = Glossary.class.getResourceAsStream(resource)) {
            if (in != null) {
                loadStream(in);
            }
        }
    }

    public void loadFile(Path path) throws IOException {
        if (path != null && Files.exists(path)) {
            try (InputStream in = Files.newInputStream(path)) {
                loadStream(in);
            }
        }
    }

    private void loadStream(InputStream in) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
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
                put(parts[0].trim(), parts[1].trim());
            }
        }
    }

    private final java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();
    public long revision() { return revision.get(); }

    public void put(String en, String zh) {
        // 词表里可能带 § 颜色代码（历史上从服务器文本学来的），入库前一律剥掉
        if (zh != null && zh.indexOf('\u00a7') >= 0) {
            zh = net.minecraft.ChatFormatting.stripFormatting(zh);
        }
        String key = en.toLowerCase(Locale.ROOT);
        if (key.length() >= 2 && Character.isLetterOrDigit(key.charAt(0))) {
            String first = key.substring(0, wordEnd(key, 0));
            phraseLengths.compute(first, (word, lengths) -> {
                int size = key.length();
                if (lengths == null) return new int[] {size};
                int pos = java.util.Arrays.binarySearch(lengths, size);
                if (pos >= 0) return lengths;
                pos = -pos - 1;
                int[] next = java.util.Arrays.copyOf(lengths, lengths.length + 1);
                System.arraycopy(lengths, pos, next, pos + 1, lengths.length - pos);
                next[pos] = size;
                return next;
            });
        }
        map.put(key, zh);
        revision.incrementAndGet();
    }

    public void clear() {
        map.clear();
        phraseLengths.clear();
        revision.incrementAndGet();
    }

    public String exact(String cleaned) {
        return map.get(cleaned.toLowerCase(Locale.ROOT));
    }

    String exactKey(String lower) {
        return map.get(lower);
    }

    private static int wordEnd(String text, int from) {
        int end = from + 1;
        while (end < text.length() && Character.isLetterOrDigit(text.charAt(end))) end++;
        return end;
    }

    public int size() {
        return map.size();
    }

    public Composition compose(String cleaned) {
        if (cleaned == null || cleaned.isEmpty() || map.isEmpty()) {
            return new Composition(cleaned == null ? "" : cleaned, 0.0);
        }
        String s = cleaned;
        int total = Normalizer.letterCount(s);
        if (total == 0) {
            return new Composition(s, 0.0);
        }
        String lower = s.toLowerCase(Locale.ROOT);
        int lenTotal = s.length();
        StringBuilder out = new StringBuilder(lenTotal + 16);
        int i = 0;
        int matched = 0;
        while (i < lenTotal) {
            char start = s.charAt(i);
            boolean canStart = Character.isLetterOrDigit(start)
                    && (i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1)));
            String best = null;
            int bestLen = 0;
            if (canStart) {
                int wordEnd = wordEnd(lower, i);
                String first = lower.substring(i, wordEnd);
                int[] lengths = phraseLengths.get(first);
                for (int j = lengths == null ? -1 : lengths.length - 1; j >= 0; j--) {
                    int len = lengths[j];
                    int end = i + len;
                    if (end > lenTotal || end < lenTotal && Character.isLetterOrDigit(s.charAt(end))) continue;
                    String zh = map.get(end == wordEnd ? first : lower.substring(i, end));
                    if (zh != null) {
                        best = zh;
                        bestLen = len;
                        break;
                    }
                }
            }
            if (best != null) {
                out.append(best);
                for (int k = i; k < i + bestLen; k++) if (Character.isLetter(s.charAt(k))) matched++;
                i += bestLen;
            } else {
                out.append(start);
                i++;
            }
        }
        return new Composition(tighten(out.toString()), (double) matched / total);
    }

    private static String tighten(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' && sb.length() > 0 && i + 1 < s.length()) {
                char prev = sb.charAt(sb.length() - 1);
                char next = s.charAt(i + 1);
                if (prev == ' ') {
                    continue;
                }
                if (Normalizer.isCjk(prev) && Normalizer.isCjk(next)) {
                    continue;
                }
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }
}
