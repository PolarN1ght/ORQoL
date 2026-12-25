package com.orqol.update;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import java.net.*;
import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.Set;
import javax.net.ssl.HttpsURLConnection;

public final class UpdateClient implements ClientModInitializer {
    static final String ROOT="https://github.com/PolarN1ght/ORQoL/releases/";
    static byte[] fetch(String relative,int limit) throws IOException {
        return fetch(relative, limit, n -> {});
    }
    static byte[] fetch(String relative,int limit,java.util.function.IntConsumer progress) throws IOException {
        URI url=URI.create(ROOT+relative);
        long until=System.nanoTime()+Duration.ofSeconds(90).toNanos();
        for (int hop=0;hop<5;hop++) {
            if (!"https".equals(url.getScheme()) || url.getUserInfo()!=null ||
                (url.getPort()!=-1 && url.getPort()!=443) ||
                !Set.of("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com").contains(url.getHost()))
                throw new IOException("Unexpected redirect");
            HttpsURLConnection conn=(HttpsURLConnection)url.toURL().openConnection();
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(10000);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent","ORPlus/10.2");
            try {
                int code=conn.getResponseCode();
                if (code==301 || code==302 || code==303 || code==307 || code==308) {
                    url=url.resolve(conn.getHeaderField("Location"));
                    continue;
                }
                if (code!=200 || conn.getContentLengthLong()>limit) throw new IOException("HTTP "+code);
                try(var in=conn.getInputStream(); var out=new ByteArrayOutputStream()) {
                    byte[] chunk=new byte[32768];
                    for(int n;(n=in.read(chunk))!=-1;) {
                        if (out.size()+n>limit || System.nanoTime()>until) throw new IOException("Download limit");
                        out.write(chunk,0,n);
                        progress.accept(out.size());
                    }
                    return out.toByteArray();
                }
            } finally { conn.disconnect(); }
        }
        throw new IOException("Redirect limit");
    }
    private static final String LEGACY_ID = "originrealmsplus_updates";
    private static final String MANIFEST = "orqol-26.3.update";

    private static boolean hasControl(FabricLoader loader) {
        if (!loader.isModLoaded(LEGACY_ID)) return true;
        try {
            // Never start a second job if the compatibility mixin didn't apply.
            Class<?> legacy = Class.forName("plus.UpdateClient", false, UpdateClient.class.getClassLoader());
            return LegacyBridge.class.isAssignableFrom(legacy);
        } catch (ClassNotFoundException | LinkageError ignored) { return false; }
    }

    // A manually installed JAR has no local receipt. Trust it for replacement only
    // after matching the publisher's signed receipt for this exact version and bytes.
    static Release installed(Apply app, String version, Release latest, byte[] latestData) throws Exception {
        byte[] data = null;
        if (Files.isRegularFile(app.state.resolve("installed.update"), LinkOption.NOFOLLOW_LINKS)) {
            byte[] saved = app.read("installed.update");
            Release known = Release.verify(saved);
            if (known.version().equals(version)) {
                known.check(app.target);
                return known;
            }
        }
        data = version.equals(latest.version()) ? latestData : fetch("download/v"+version+"/"+MANIFEST,512);
        Release current = Release.verify(data);
        if (!current.version().equals(version)) throw new IOException("Wrong local version");
        current.check(app.target);
        app.save("installed.update",data);
        return current;
    }

    @Override public void onInitializeClient(){
        var loader=FabricLoader.getInstance();
        if (!hasControl(loader)) {
            System.out.println("[ORPlus Update] Deferring to existing pack updater");
            return;
        }
        var mod=loader.getModContainer("orqol").orElseThrow();
        String version=mod.getMetadata().getVersion().getFriendlyString();
        if (!version.matches("[0-9]+\\.[0-9]+\\.[0-9]+") || mod.getOrigin().getPaths().size()!=1) return;
        Path origin=mod.getOrigin().getPaths().getFirst();
        if (!Files.isRegularFile(origin,LinkOption.NOFOLLOW_LINKS) || !origin.getFileName().toString().endsWith(".jar")) return;
        UpdateUi ui = new UpdateUi();
        ui.register();
        Thread.ofPlatform().daemon(true).name("ORPlus signed releases").start(()->{
            try {
                Apply app = new Apply(loader.getGameDir(),origin.getFileName().toString());
                if (!origin.toRealPath().equals(app.target) || app.disabled()) return;
                try (var channel=app.lockFile(); var lock=channel.tryLock()) {
                    if (lock==null) return;
                    System.out.println("[ORPlus Update] Built-in check: "+version);
                    byte[] data=fetch("latest/download/"+MANIFEST,512);
                    Release next=Release.verify(data);
                    if (!next.isNewerThan(version) && !next.version().equals(version)) {
                        System.out.println("[ORPlus Update] Installed version ahead of channel: "+version);
                        return;
                    }
                    Release old=installed(app,version,next,data);
                    if (!next.newerThan(old)) {
                        System.out.println("[ORPlus Update] Already current: "+old.version());
                        return;
                    }
                    ui.announce(old.version(),next);
                    byte[] bytes=fetch("download/v"+next.version()+"/ORPlus-"+next.version()+"-fabric-26.3.jar",next.size(),ui::progress);
                    ui.status(UpdateUi.Phase.VERIFY);
                    next.check(bytes);
                    app.save("ORPlus.pending",bytes);
                    app.save("pending.update",data);
                    Runtime.getRuntime().addShutdownHook(new Thread(()->{
                        try { app.startWorker(old,next); }
                        catch(Exception ignored){System.err.println("[ORPlus Update] Deferred until a future launch");}
                    },"ORPlus update after exit"));
                    ui.status(UpdateUi.Phase.READY);
                    System.out.println("[ORPlus Update] Verified "+next.version()+", scheduled after normal exit");
                }
            } catch(Exception e) {
                ui.status(UpdateUi.Phase.FAILED);
                System.err.println("[ORPlus Update] Unavailable, existing version retained: "+e.getClass().getSimpleName());
            }
        });
    }
}
