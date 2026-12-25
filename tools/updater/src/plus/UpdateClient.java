package plus;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import java.net.*;
import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.Set;
import java.security.*;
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
            conn.setRequestProperty("User-Agent","OriginRealmsPlus/1.1");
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
    static byte[] fingerprint(Path path) throws Exception {
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>1048576) throw new IOException("Helper");
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
    }
    @Override public void onInitializeClient(){
        var loader=FabricLoader.getInstance();
        var mod=loader.getModContainer("orqol");
        if (mod.isEmpty()) return;
        UpdateUi ui = new UpdateUi();
        ui.register();
        Thread.ofPlatform().daemon(true).name("ORPlus signed releases").start(()->{
            try {
                Apply app=new Apply(loader.getGameDir());
                if (mod.get().getOrigin().getPaths().size()!=1 ||
                    !mod.get().getOrigin().getPaths().getFirst().toRealPath().equals(app.target)) return;
                Release old=app.receipt("installed.update");
                if(!old.version().equals(mod.get().getMetadata().getVersion().getFriendlyString())) return;
                byte[] self=fingerprint(app.helper);
                byte[] data=fetch("latest/download/orqol-26.3.update",512);
                Release next=Release.verify(data);
                if (!next.newerThan(old)) {
                    System.out.println("[ORPlus Update] Already current: "+old.version());
                    return;
                }
                old.check(app.target);
                ui.announce(old.version(),next);
                byte[] bytes=fetch("download/v"+next.version()+"/ORPlus-"+next.version()+"-fabric-26.3.jar",next.size(),ui::progress);
                ui.status(UpdateUi.Phase.VERIFY);
                next.check(bytes);
                app.save("ORPlus.pending",bytes);
                app.save("pending.update",data);
                Runtime.getRuntime().addShutdownHook(new Thread(()->{
                    try {
                        if(!MessageDigest.isEqual(self,fingerprint(app.helper))) return;
                        boolean win=File.separatorChar=='\\';
                        Path java=Path.of(System.getProperty("java.home"),"bin",win?"javaw.exe":"java");
                        var proc=new ProcessBuilder(java.toString(),"-Xmx224m","-cp",app.helper.toString(),
                            "plus.Apply",String.valueOf(ProcessHandle.current().pid())).directory(app.base.toFile());
                        proc.environment().keySet().removeIf(k->Set.of("_JAVA_OPTIONS","JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","CLASSPATH").contains(k));
                        proc.redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                    } catch(Exception ignored){System.err.println("[ORPlus Update] Deferred until a future launch");}
                },"ORPlus update after exit"));
                ui.status(UpdateUi.Phase.READY);
                System.out.println("[ORPlus Update] Verified "+next.version()+", scheduled after normal exit");
            } catch(Exception e) {
                ui.status(UpdateUi.Phase.FAILED);
                System.err.println("[ORPlus Update] Unavailable, existing version retained: "+e.getClass().getSimpleName());
            }
        });
    }
    public static void main(String[] args) throws Exception {
        Release next=Release.verify(fetch("latest/download/orqol-26.3.update",512));
        next.check(fetch("download/v"+next.version()+"/ORPlus-"+next.version()+"-fabric-26.3.jar",next.size()));
        System.out.println("Verified public download: "+next.version());
    }
}
