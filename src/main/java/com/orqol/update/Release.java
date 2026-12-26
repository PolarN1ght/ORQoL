package com.orqol.update;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.jar.JarInputStream;

record Release(String version, int size, String digest) {
    static final int LIMIT = 48 * 1024 * 1024;
    static Release verify(byte[] data) throws Exception {
        if (data.length > 512) throw new IOException("Manifest size");
        String[] f = new String(data, StandardCharsets.US_ASCII).split("\n", -1);
        if (f.length != 7 || !f[6].isEmpty() || !f[0].equals("ORQOL1") || !f[1].equals("26.3")
            || !f[2].matches("(?:0|[1-9][0-9]{0,5})(?:\\.(?:0|[1-9][0-9]{0,5})){2}")
            || !f[3].matches("[1-9][0-9]{0,7}") || !f[4].matches("[a-f0-9]{64}")) throw new IOException("Format");
        int size = Integer.parseInt(f[3]);
        if (size > LIMIT) throw new IOException("Oversize");
        try (InputStream in = Release.class.getResourceAsStream("release-public.txt")) {
            byte[] key = Base64.getDecoder().decode(new String(in.readAllBytes(),StandardCharsets.US_ASCII).trim());
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initVerify(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(key)));
            sig.update(data, 0, data.length - f[5].length() - 1);
            if (!sig.verify(Base64.getDecoder().decode(f[5]))) throw new SignatureException();
        }
        return new Release(f[2], size, f[4]);
    }
    boolean newerThan(Release other) { return isNewerThan(other.version()); }
    boolean isNewerThan(String other) {
        return Runtime.Version.parse(version.replaceFirst("(\\.0)+$","")).compareTo(
            Runtime.Version.parse(other.replaceFirst("(\\.0)+$",""))) > 0;
    }
    void check(byte[] jar) throws Exception {
        if (jar.length != size || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar)).equals(digest))
            throw new IOException("Bad payload");
        boolean release = false, metadata = false;
        try (var z = new JarInputStream(new ByteArrayInputStream(jar))) {
            for (var e=z.getNextJarEntry();e!=null;e=z.getNextJarEntry()) {
                String n=e.getName();
                if (n.equals("fabric.mod.json")) {
                    String json=new String(z.readNBytes(16384),StandardCharsets.UTF_8).replaceAll("\\s+","");
                    metadata=json.contains("\"id\":\"orqol\"") && json.contains("\"version\":\""+version+"\"");
                }
                if (n.equals("orqol-build.properties"))
                    release=new String(z.readNBytes(128),StandardCharsets.US_ASCII).trim().equals("release=true");
                if (n.startsWith("com/orqol/music/") || n.startsWith("com/orqol/fishing/") ||
                    n.contains("context-probe.enabled") || n.contains("AutoFishing.class")) throw new IOException("Internal");
            }
        }
        if (!release || !metadata) throw new IOException("Wrong artifact");
    }
    void check(Path file) throws Exception { checkedBytes(file); }
    byte[] checkedBytes(Path file) throws Exception {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file)!=size) throw new IOException("Missing file");
        try (var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(size+1);
            check(bytes);
            return bytes;
        }
    }
}
