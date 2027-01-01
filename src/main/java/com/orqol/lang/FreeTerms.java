package com.orqol.lang;

import com.linguafranca.NameGuard;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lock specific game terms before free MT. Keep one source of truth for both directions. */
final class FreeTerms {
    private static volatile Rules rules;
    private record Phrases(Pattern pattern, Map<String,String> words) {}
    private record Rules(int revision, Phrases inbound, Phrases outbound) {}

    private static Phrases phrases(Map<String,String> words, boolean en) {
        String alternatives = words.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).collect(java.util.stream.Collectors.joining("|"));
        String expression = alternatives.isEmpty() ? "(?!)" : en
                ? "(?i)(?<![a-z0-9_])(?:" + alternatives + ")(?![a-z0-9_])" : alternatives;
        return new Phrases(Pattern.compile(expression), Map.copyOf(words));
    }

    private static synchronized Rules load(int revision) {
        if (rules != null && rules.revision == revision) return rules;
        Map<String,String> inbound = new LinkedHashMap<>(), outbound = new LinkedHashMap<>();
        try (var file = FreeTerms.class.getResourceAsStream("/assets/orqol/lang/lf-free-terms.txt")) {
            if (file != null) try (var reader = new BufferedReader(new InputStreamReader(file, StandardCharsets.UTF_8))) {
                String en;
                while ((en = reader.readLine()) != null) {
                    if (en.isBlank() || en.startsWith("#")) continue;
                    String zh = Lang.dictionaryExact(en);
                    if (zh == null || zh.isBlank() || zh.matches(".*[{}<>/§\\r\\n].*")) continue;
                    inbound.put(en.toLowerCase(Locale.ROOT), zh);
                    if (zh.length() >= 2)
                        outbound.merge(zh, en, (old, next) -> old.length() <= next.length() ? old : next);
                }
            }
        } catch (java.io.IOException ex) {
            com.linguafranca.core.LogOnce.warn("free.terms", "Cannot load game term list");
        }
        return rules = new Rules(revision, phrases(inbound, true), phrases(outbound, false));
    }

    static NameGuard.Masked lock(NameGuard.Masked source, boolean outbound) {
        var current = rules;
        if (current == null || current.revision != Lang.revision()) current = load(Lang.revision());
        Phrases labels = outbound ? current.outbound : current.inbound;
        var m = labels.pattern.matcher(source.text());
        if (!m.find()) return source;
        List<String> tokens = new ArrayList<>(source.tokens());
        StringBuilder text = new StringBuilder();
        do {
            String term = labels.words.get(outbound ? m.group() : m.group().toLowerCase(Locale.ROOT));
            m.appendReplacement(text, Matcher.quoteReplacement("{{" + tokens.size() + "}}"));
            tokens.add(term);
        } while (m.find());
        m.appendTail(text);
        return new NameGuard.Masked(text.toString(), tokens);
    }

    private FreeTerms() {}
}
