package plus;

import java.io.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Offline finalizer. No HTTP, shell, arbitrary destinations, or loading downloaded classes. */
public final class Apply {
    static final String UPDATER="OriginRealmsPlus-Update.jar";
    final Path base, mods, state, target, helper;
    Apply(Path game) throws IOException {
        base=game.toRealPath();
        mods=base.resolve("mods");
        state=base.resolve("orplus-update");
        target=mods.resolve("ORPlus.jar");
        helper=mods.resolve(UPDATER);
        for (Path dir:new Path[]{mods,state})
            if (!Files.isDirectory(dir,NOFOLLOW_LINKS) || !dir.toRealPath().equals(dir)) throw new IOException("Unexpected directory");
        for(Path file:new Path[]{helper,target})
            if (!Files.isRegularFile(file,NOFOLLOW_LINKS) || !file.toRealPath().equals(file)) throw new IOException("Unexpected file");
    }
    Path file(String name){return state.resolve(name);}
    Release receipt(String name) throws Exception {
        Path path=file(name);
        if (!Files.isRegularFile(path,NOFOLLOW_LINKS) || Files.size(path)>512) throw new IOException("Missing receipt");
        return Release.verify(Files.readAllBytes(path));
    }
    // Atomic rename on the same volume only. A locked file leaves the old one in place.
    void save(String name,byte[] bytes) throws IOException {
        Path tmp=Files.createTempFile(state,"orplus-",".tmp");
        try {
            Files.write(tmp,bytes,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
            Files.move(tmp,file(name),ATOMIC_MOVE,REPLACE_EXISTING);
        } finally {Files.deleteIfExists(tmp);}
    }
    void install() throws Exception {
        Release old=receipt("installed.update"), next=receipt("pending.update");
        if (!next.newerThan(old)) throw new IOException("Downgrade or replay");
        old.check(target);
        Path pending=file("ORPlus.pending");
        next.check(pending);
        save("previous.backup", Files.readAllBytes(target));
        old.check(file("previous.backup"));
        save("previous.update", Files.readAllBytes(file("installed.update")));
        Files.move(pending,target,ATOMIC_MOVE,REPLACE_EXISTING);
        try {
            next.check(target);
            Files.move(file("pending.update"),file("installed.update"),ATOMIC_MOVE,REPLACE_EXISTING);
        } catch (Exception failure) {
            old.check(file("previous.backup"));
            Files.move(file("previous.backup"),target,ATOMIC_MOVE,REPLACE_EXISTING);
            throw failure;
        }
    }
    public static void main(String[] args) throws Exception {
        if (args.length!=1) return;
        var parent=ProcessHandle.of(Long.parseLong(args[0]));
        if (parent.isPresent()) parent.get().onExit().get(45,TimeUnit.SECONDS);
        new Apply(Path.of(".")).install();
    }
}
