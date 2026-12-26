package com.orqol.update;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import java.io.IOException;
import java.nio.file.*;

public final class UpdateClient implements ClientModInitializer {
    private static final String LEGACY_ID = "originrealmsplus_updates";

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
        data = version.equals(latest.version()) ? latestData : ReleaseSources.LIVE.installed(version).receipt();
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
                    var selected = ReleaseSources.LIVE.latest();
                    byte[] data = selected.receipt();
                    Release next = selected.release();
                    System.out.println("[ORPlus Update] Verified channel: " + selected.site() + " " + next.version());
                    if (!next.isNewerThan(version) && !next.version().equals(version)) {
                        System.out.println("[ORPlus Update] Installed version ahead of channel: "+version);
                        return;
                    }
                    Release old=installed(app,version,next,data);
                    if (!next.newerThan(old)) {
                        System.out.println("[ORPlus Update] Already current: "+old.version());
                        return;
                    }
                    ui.announce(old.version(),next,selected.site());
                    byte[] bytes = ReleaseSources.LIVE.payload(selected,ui::progress);
                    ui.status(UpdateUi.Phase.VERIFY);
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
