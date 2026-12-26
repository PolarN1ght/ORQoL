package com.orqol.update;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.*;
import java.util.function.IntConsumer;
import javax.net.ssl.HttpsURLConnection;

/** The mirrors carry identical signed receipts. A mirror can never supply a download URL. */
final class ReleaseSources {
    static final String RECEIPT = "orqol-26.3.update";
    static final IntConsumer SILENT = n -> {};
    enum Site {
        CNB("https://cnb.cool/ORqol/ORqol/-/releases/", Set.of("cnb.cool", "asset.cnb.cool")),
        GITHUB("https://github.com/PolarN1ght/ORQoL/releases/",
            Set.of("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"));
        final String root;
        final Set<String> hosts;
        Site(String root, Set<String> hosts) { this.root = root; this.hosts = hosts; }
        Site other() { return this == CNB ? GITHUB : CNB; }
    }
    interface Transport {
        byte[] get(Site site, String path, int limit, IntConsumer progress) throws IOException;
    }
    record Candidate(Site site, Release release, byte[] receipt) {}
    static final ReleaseSources LIVE = new ReleaseSources(ReleaseSources::download);
    private final Transport transport;
    ReleaseSources(Transport transport) { this.transport = transport; }

    private Candidate receipt(Site site, String path) throws Exception {
        byte[] data = transport.get(site, path, 512, SILENT);
        return new Candidate(site, Release.verify(data), data);
    }

    Candidate latest() throws Exception {
        ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
        var done = new ExecutorCompletionService<Candidate>(pool);
        try {
            for (Site site : Site.values())
                done.submit(() -> receipt(site, "latest/download/" + RECEIPT));
            Candidate best = null;
            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            for (int i = 0; i < Site.values().length; i++) {
                Future<Candidate> ready = done.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (ready == null) break;
                Candidate item;
                try { item = ready.get(); }
                catch (ExecutionException unavailable) { continue; }
                if (best != null && item.release.version().equals(best.release.version())
                        && !item.release.equals(best.release)) throw new IOException("Conflicting receipts");
                if (best == null || item.release.newerThan(best.release) ||
                        (item.release.equals(best.release) && item.site == Site.CNB)) best = item;
            }
            if (best == null) throw new IOException("No verified update channel");
            return best;
        } finally { pool.shutdownNow(); }
    }

    Candidate installed(String version) throws IOException {
        for (Site site : Site.values()) {
            try {
                Candidate c = receipt(site, "download/v" + version + "/" + RECEIPT);
                if (c.release.version().equals(version)) return c;
            } catch (Exception unavailable) { /* try the other signed copy */ }
        }
        throw new IOException("Missing local version receipt");
    }

    byte[] payload(Candidate selected, IntConsumer progress) throws IOException {
        Release release = selected.release;
        String path = "download/v" + release.version() + "/ORPlus-" + release.version() + "-fabric-26.3.jar";
        for (Site site : new Site[]{selected.site, selected.site.other()}) {
            try {
                progress.accept(0);
                byte[] bytes = transport.get(site, path, release.size(), progress);
                release.check(bytes);
                return bytes;
            } catch (Exception unavailable) {
                System.err.println("[ORPlus Update] Rejected download from " + site);
            }
        }
        throw new IOException("No verified payload");
    }

    static void checkHost(Site site, URI url) throws IOException {
        if (!"https".equals(url.getScheme()) || url.getHost() == null || url.getUserInfo() != null ||
            (url.getPort() != -1 && url.getPort() != 443) || !site.hosts.contains(url.getHost()))
            throw new IOException("Unexpected redirect");
    }

    static byte[] download(Site site, String path, int limit, IntConsumer progress) throws IOException {
        URI url = URI.create(site.root + path);
        boolean small = limit <= 98304;
        long until = System.nanoTime() + Duration.ofSeconds(small ? 14 : 90).toNanos();
        for (int hop = 0; hop < 5; hop++) {
            checkHost(site, url);
            if (Thread.currentThread().isInterrupted() || System.nanoTime() > until) throw new IOException("Timeout");
            HttpsURLConnection conn = (HttpsURLConnection)url.toURL().openConnection();
            conn.setConnectTimeout(small ? 4500 : 7000);
            conn.setReadTimeout(small ? 5500 : 10000);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", "ORPlus/10.3");
            try {
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = conn.getHeaderField("Location");
                    if (location == null) throw new IOException("Missing redirect");
                    url = url.resolve(location);
                    continue;
                }
                if (code != 200 || conn.getContentLengthLong() > limit) throw new IOException("HTTP " + code);
                try (var in = conn.getInputStream(); var out = new ByteArrayOutputStream()) {
                    byte[] chunk = new byte[32768];
                    for (int n; (n = in.read(chunk)) != -1;) {
                        if (out.size() + n > limit || System.nanoTime() > until || Thread.currentThread().isInterrupted())
                            throw new IOException("Download limit");
                        out.write(chunk, 0, n);
                        progress.accept(out.size());
                    }
                    return out.toByteArray();
                }
            } finally { conn.disconnect(); }
        }
        throw new IOException("Redirect limit");
    }
}
