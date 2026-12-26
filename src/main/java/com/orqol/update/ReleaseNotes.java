package com.orqol.update;

import com.google.gson.JsonParser;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import javax.net.ssl.HttpsURLConnection;

final class ReleaseNotes {
    // Untrusted display text only. Version and download location come from the signed manifest.
    static String read(String version, ReleaseSources.Site preferred) {
        for (var site : new ReleaseSources.Site[]{preferred, preferred.other()}) {
            try {
                if (site == ReleaseSources.Site.CNB) {
                    byte[] data = ReleaseSources.download(site, "download/v" + version + "/CHANGELOG.md",
                        98304, ReleaseSources.SILENT);
                    String note = format(new String(data, StandardCharsets.UTF_8), version, true);
                    if (!note.isBlank()) return note;
                } else {
                    String note = github(version);
                    if (!note.isBlank()) return note;
                }
            } catch (Exception ignored) { }
        }
        return "暂时无法读取日志。可在 CNB 或 GitHub 的 OR+ 发布页查看 v" + version + " 的更新内容。";
    }

    private static String github(String version) {
        for (boolean raw : new boolean[]{true, false}) {
            try {
                String url = raw
                    ? "https://raw.githubusercontent.com/PolarN1ght/ORQoL/v" + version + "/CHANGELOG.md"
                    : "https://api.github.com/repos/PolarN1ght/ORQoL/releases/tags/v" + version;
                HttpsURLConnection conn = (HttpsURLConnection)URI.create(url).toURL().openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(5000);
                conn.setRequestProperty("User-Agent", "ORPlus/10.3");
                try {
                    if (conn.getResponseCode() != 200) continue;
                    try (var in = conn.getInputStream()) {
                        String body = new String(in.readNBytes(98304), StandardCharsets.UTF_8);
                        if (!raw) body = JsonParser.parseString(body).getAsJsonObject().get("body").getAsString();
                        String note = format(body, version, raw);
                        if (!note.isBlank()) return note;
                    }
                } finally { conn.disconnect(); }
            } catch (Exception ignored) { }
        }
        return "";
    }

    static String format(String body, String version, boolean raw) {
        var lines = body.lines();
        if (raw) lines = lines.dropWhile(s -> !s.startsWith("## " + version + " ")).skip(1);
        return lines.takeWhile(s -> !s.startsWith("## "))
            .filter(s -> s.startsWith("- ")).limit(48)
            .map(s -> "•　" + s.substring(2).replace("**", "").replace("\u0060", "")
                .replaceAll("[\\p{Cc}\\p{Cf}§]", ""))
            .collect(Collectors.joining("\n"));
    }
}
