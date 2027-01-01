package com.linguafranca.core;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Exact chat shortcuts from LF. Never used for book, tooltip, NPC or HUD text. */
public final class ChatPhrases {
    private static volatile Map<String,String> phrases = load(null);
    public static void reload(Path file) { phrases = load(file); }
    private static Map<String,String> load(Path file) {
        var entries = new HashMap<String,String>();
        try (var stream = ChatPhrases.class.getResourceAsStream("/assets/orqol/lang/lf-chat.tsv")) {
            if (stream != null) try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                read(reader, entries);
            }
            if (file != null && Files.isRegularFile(file) && Files.size(file) <= 512_000) {
                try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { read(reader, entries); }
            }
        } catch (java.io.IOException e) { LogOnce.warn("chat.rules", "Failed to read chat rules"); }
        return Map.copyOf(entries);
    }
    private static void read(BufferedReader in, Map<String,String> target) throws java.io.IOException {
        String line;
        while ((line = in.readLine()) != null) {
            if (line.startsWith("#")) continue;
            String[] pair = line.split("\\t", 3);
            if (pair.length < 2 || pair[0].isBlank() || pair[0].length() > 80 || !Normalizer.hasCjk(pair[1])
                    || pair[1].length() > 128 || pair[1].contains("/") || pair[1].contains("§")) continue;
            target.put(pair[0].strip().toLowerCase(Locale.ROOT),pair[1].strip());
        }
    }
    public static String exact(String s) {
        return s == null || s.length() > 80 ? null : phrases.get(s.strip().toLowerCase(Locale.ROOT));
    }
    private ChatPhrases() {}
}
