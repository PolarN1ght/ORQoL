package com.orqol.stash;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;

/** Low to high priority, as stored by PackRepository. No render/tick callbacks. */
public final class ResourcePackOrder {
    private ResourcePackOrder() {}
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final ThreadLocal<Boolean> PREVIEW = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> CHANGED = new ThreadLocal<>();
    private static volatile String server = "";
    private static Profiles profiles;

    public record Anchor(String uuid, String lower, String higher, int rank) {}
    private static final class Profiles {
        Map<String,List<Anchor>> servers = new LinkedHashMap<>();
    }

    static String normalize(String address) {
        if (address == null) return "";
        String s = address.strip().toLowerCase(Locale.ROOT).replaceFirst(":25565$", "");
        return s.matches("(?:[a-z0-9-]+\\.)*originrealms\\.com(?::[0-9]{1,5})?") ? s : "";
    }

    public static void connecting(String address) { server = normalize(address); }

    public static boolean enabled() {
        if (server.isEmpty()) return false;
        var cfg = OrqolConfig.get();
        return cfg.resourcePackOrder && !cfg.safeMode;
    }

    public static boolean managed(Pack p) {
        return p.getPackSource() == PackSource.SERVER && enabled();
    }

    private static String uuid(Pack p) {
        String id = p.getId();
        return id.substring(id.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean local(Pack p) {
        return p.getPackSource() != PackSource.SERVER && !p.isFixedPosition() && !p.getId().equals("vanilla");
    }

    /** Snapshot only movable neighbors. Fixed mod assets can change count on every restart. */
    static List<Anchor> capture(List<Pack> selected) {
        var out = new ArrayList<Anchor>();
        int rank = 0;
        String lower = "";
        for (int i = 0; i < selected.size(); i++) {
            Pack p = selected.get(i);
            if (local(p)) {
                lower = p.getId();
                rank++;
            } else if (p.getPackSource() == PackSource.SERVER) {
                String higher = "";
                for (int j = i + 1; j < selected.size(); j++) {
                    if (local(selected.get(j))) { higher = selected.get(j).getId(); break; }
                }
                out.add(new Anchor(uuid(p), lower, higher, rank));
            }
        }
        return List.copyOf(out);
    }

    private static int insertion(List<Pack> packs, Anchor a) {
        int lower = -1, higher = -1, fallback = -1, last = -1, rank = 0;
        for (int i = 0; i < packs.size(); i++) {
            Pack p = packs.get(i);
            if (!local(p)) continue;
            if (p.getId().equals(a.lower())) lower = i;
            if (p.getId().equals(a.higher())) higher = i;
            if (rank++ == a.rank()) fallback = i;
            last = i;
        }
        if (higher >= 0) return higher;
        if (lower >= 0) return lower + 1;
        if (fallback >= 0) return fallback;
        if (last >= 0) return last + 1;
        int end = packs.size();
        while (end > 0 && packs.get(end - 1).isFixedPosition()
                && packs.get(end - 1).getDefaultPosition() == Pack.Position.TOP) end--;
        return end;
    }

    static List<Pack> restore(List<Pack> selected, List<Anchor> saved) {
        if (saved == null || saved.isEmpty() || selected.isEmpty()) return selected;
        var servers = new LinkedHashMap<String,Pack>();
        var base = new ArrayList<Pack>();
        for (Pack p : selected) {
            if (p.getPackSource() == PackSource.SERVER) {
                if (servers.put(uuid(p), p) != null) return selected;
            } else base.add(p);
        }
        if (servers.isEmpty()) return selected;
        var slots = new TreeMap<Integer,List<Pack>>(Comparator.reverseOrder());
        for (Anchor a : saved) {
            Pack p = servers.remove(a.uuid());
            // Only infer a replacement UUID for an unambiguous single-pack update.
            if (p == null && saved.size() == 1 && servers.size() == 1) {
                p = servers.values().iterator().next();
                servers.clear();
            }
            if (p != null) slots.computeIfAbsent(insertion(base, a), k -> new ArrayList<>()).add(p);
        }
        // Unknown multi-pack layout: keep the server's order rather than guessing or dropping entries.
        if (!servers.isEmpty()) return selected;
        slots.forEach((index, group) -> base.addAll(index, group));
        return base.equals(selected) ? selected : List.copyOf(base);
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("orqol-pack-order.json");
    }

    private static Profiles read() {
        if (profiles != null) return profiles;
        Path path = file();
        try {
            Profiles data = Files.exists(path) ? JSON.fromJson(Files.readString(path), Profiles.class) : new Profiles();
            Objects.requireNonNull(data.servers);
            for (var list : data.servers.values()) for (Anchor a : list) Objects.requireNonNull(a.uuid());
            return profiles = data;
        } catch (Exception e) {
            OrQol.LOGGER.warn("[OR+] Cannot load pack anchors, keeping vanilla order", e);
            return null;
        }
    }

    public static synchronized List<Pack> reorder(List<Pack> selected) {
        if (PREVIEW.get() != null || !enabled() || selected.stream().noneMatch(ResourcePackOrder::managed))
            return selected;
        Profiles data = read();
        return data == null ? selected : restore(selected, data.servers.get(server));
    }

    public static List<Anchor> snapshot(List<Pack> display) {
        return enabled() ? capture(display.reversed()) : List.of();
    }

    private static synchronized void save(List<Anchor> order) {
        Profiles data = read();
        String address = server;
        if (data == null || address.isEmpty() || order.isEmpty() || order.equals(data.servers.get(address))) return;
        var updated = new Profiles();
        updated.servers.putAll(data.servers);
        updated.servers.put(address, order);
        Path path = file();
        Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(tmp, JSON.toJson(updated));
            try { Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING); }
            profiles = updated;
        } catch (Exception e) {
            OrQol.LOGGER.warn("[OR+] Cannot save server resource pack order", e);
        }
    }

    /** RowGlide previews the new list before Done. Never restore the previous order during preview. */
    public static void preview(Runnable action) {
        if (!enabled() || PREVIEW.get() != null) { action.run(); return; }
        PREVIEW.set(true);
        try { action.run(); } finally { PREVIEW.remove(); }
    }

    public static void commit(List<Anchor> before, List<Pack> display, Runnable action) {
        var now = snapshot(display);
        if (now.isEmpty() || before.equals(now)) { action.run(); return; }
        save(now);
        CHANGED.set(true);
        try { action.run(); } finally { CHANGED.remove(); }
    }

    public static boolean changed() { return CHANGED.get() != null; }
}
