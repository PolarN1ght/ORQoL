package com.orqol.update;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarInputStream;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Offline finalizer. Runs outside Fabric without opening the installed JAR on the VM class path. */
public final class Apply {
    private static final String PACKAGE = "com/orqol/update/";
    private static final Set<String> WORKER = Set.of("Apply.class", "Release.class", "release-public.txt");
    final Path base, state, target;

    Apply(Path game, String filename) throws IOException {
        base = game.toRealPath();
        Path mods = base.resolve("mods");
        state = base.resolve("orplus-update");
        target = mods.resolve(filename);
        if (!filename.endsWith(".jar") || !filename.equals(target.getFileName().toString())
                || !mods.equals(target.getParent()) || !Files.isDirectory(mods, NOFOLLOW_LINKS)
                || !mods.equals(mods.toRealPath()) || !Files.isRegularFile(target, NOFOLLOW_LINKS)
                || !target.equals(target.toRealPath())) throw new IOException("Unexpected mod path");
        if (Files.notExists(state, NOFOLLOW_LINKS)) Files.createDirectory(state);
        if (!Files.isDirectory(state, NOFOLLOW_LINKS) || !state.equals(state.toRealPath()))
            throw new IOException("Unexpected state directory");
    }
    boolean disabled() { return !Files.notExists(state.resolve("disabled"), NOFOLLOW_LINKS); }
    FileChannel lockFile() throws IOException {
        return FileChannel.open(state.resolve("update.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE, NOFOLLOW_LINKS);
    }
    byte[] read(String name) throws IOException {
        Path path = state.resolve(name);
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.size(path)>512) throw new IOException("Missing receipt");
        try (var in = Files.newInputStream(path, NOFOLLOW_LINKS)) { return in.readNBytes(513); }
    }
    void save(String name,byte[] bytes) throws IOException {
        Path tmp = Files.createTempFile(state,"orplus-",".tmp");
        try {
            Files.write(tmp,bytes,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
            Files.move(tmp,state.resolve(name),ATOMIC_MOVE,REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }

    // Windows locks JARs on the class path. Extract only the two offline classes and
    // their public key from the authenticated, currently installed version, never the download.
    void startWorker(Release old, Release next) throws Exception {
        if (disabled()) return;
        Path root = Files.createTempDirectory(state, "exit-");
        boolean started = false;
        try {
            Path dir = Files.createDirectories(root.resolve(PACKAGE));
            try (var jar = new JarInputStream(new ByteArrayInputStream(old.checkedBytes(target)))) {
                int count = 0;
                for (var e=jar.getNextJarEntry(); e!=null; e=jar.getNextJarEntry()) {
                    if (!e.getName().startsWith(PACKAGE)) continue;
                    String name = e.getName().substring(PACKAGE.length());
                    if (!WORKER.contains(name)) continue;
                    Files.copy(jar, dir.resolve(name));
                    count++;
                }
                if (count != WORKER.size()) throw new IOException("Incomplete worker");
            }
            boolean win = File.separatorChar=='\\';
            Path java = Path.of(System.getProperty("java.home"),"bin",win?"javaw.exe":"java");
            if (root.toString().indexOf(File.pathSeparatorChar)>=0) throw new IOException("Invalid classpath");
            var proc = new ProcessBuilder(java.toString(), "-Xmx320m", "-cp", root.toString(),
                Apply.class.getName(), Long.toString(ProcessHandle.current().pid()),
                target.getFileName().toString(), old.digest(), next.digest()).directory(base.toFile());
            proc.environment().keySet().removeIf(k->Set.of("_JAVA_OPTIONS","JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","CLASSPATH").contains(k));
            proc.redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            started = true;
        } finally {
            if (!started) clean(root);
        }
    }

    private static void clean(Path root) throws IOException {
        Path dir = root.resolve(PACKAGE);
        for (String name : WORKER) Files.deleteIfExists(dir.resolve(name));
        while (!dir.equals(root)) { Files.deleteIfExists(dir); dir=dir.getParent(); }
        Files.deleteIfExists(root);
    }

    void install(String currentDigest, String pendingDigest) throws Exception {
        try (var channel=lockFile(); var lock=channel.tryLock()) {
            if (lock==null || disabled()) throw new IOException("Busy or disabled");
            byte[] installed = read("installed.update"), manifest = read("pending.update");
            Release old = Release.verify(installed), next = Release.verify(manifest);
            if (!old.digest().equals(currentDigest) || !next.digest().equals(pendingDigest)
                    || !next.newerThan(old)) throw new IOException("Release changed or not newer");
            Path pending = state.resolve("ORPlus.pending");
            next.check(pending);
            save("previous.backup",old.checkedBytes(target));
            old.check(state.resolve("previous.backup"));
            save("previous.update",installed);
            Files.move(pending,target,ATOMIC_MOVE,REPLACE_EXISTING);
            try {
                next.check(target);
                save("installed.update",manifest);
            } catch (Exception failure) {
                old.check(state.resolve("previous.backup"));
                Files.move(state.resolve("previous.backup"),target,ATOMIC_MOVE,REPLACE_EXISTING);
                throw failure;
            }
            Files.deleteIfExists(state.resolve("pending.update"));
        }
    }
    public static void main(String[] args) throws Exception {
        if (args.length!=4) throw new IllegalArgumentException();
        Path root = Path.of(Apply.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try {
            var parent = ProcessHandle.of(Long.parseLong(args[0]));
            if (parent.isPresent()) parent.get().onExit().get(45,TimeUnit.SECONDS);
            new Apply(Path.of("."),args[1]).install(args[2],args[3]);
        } finally {
            if (root.getFileName().toString().matches("exit-[0-9]+")
                    && root.getParent().equals(Path.of(".").toRealPath().resolve("orplus-update"))) clean(root);
        }
    }
}
