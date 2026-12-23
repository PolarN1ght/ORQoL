package com.linguafranca;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.nio.file.Files;
import java.nio.file.Path;

/** config/orqol-lingua.json，首次启动自动生成。 */
public final class LinguaConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static volatile LinguaConfig instance;

    // 运行时由 OR+ 统一设置，不在第二份配置文件里保存重复开关。
    public transient volatile boolean enabled;
    public transient boolean translateChat, translateTooltip, translateItemName, translateItemLore;
    public int maxCache = 200000;
    public transient boolean debugMetrics;
    public String[] protectedNames = new String[0];
    public transient boolean translateOutbound, useDefaultFontForChinese, translateTextDisplay;
    public transient boolean translateAdvancements, translateSigns, translateTabList, translateBossBar;
    /** Tab 和 Boss 条适用的服务器，留空表示所有服务器。 */
    public String tabBossServers = "wynncraft";
    public boolean compatSafeMode = false;

    public static void save(Path path, LinguaConfig cfg) {
        try {
            if (cfg == null || path == null) {
                return;
            }
            java.nio.file.Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(cfg));
        } catch (Exception ignored) {
        }
    }

    public static LinguaConfig get() {
        return instance;
    }

    public static LinguaConfig load(Path path) {
        LinguaConfig cfg = null;
        try {
            if (Files.exists(path)) {
                cfg = GSON.fromJson(Files.readString(path), LinguaConfig.class);
            }
            if (cfg == null) {
                cfg = new LinguaConfig();
            }
            if (!Files.exists(path)) {
                Files.createDirectories(path.getParent());
                Files.writeString(path, GSON.toJson(cfg));
            }
            instance = cfg;
        } catch (Exception e) {
            cfg = new LinguaConfig();
            instance = cfg;
        }
        return cfg;
    }
}
