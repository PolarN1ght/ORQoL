package com.linguafranca;

import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

/** 当前在哪个服：用来分文件存译文，国服/外服互不干扰。 */
public final class ServerScope {
    private static final Pattern NON_SAFE = Pattern.compile("[^a-z0-9._-]");
    private static volatile String lastRawIp;
    private static volatile String lastScoped;

    private ServerScope() {
    }

    public static String current() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                return "menu";
            }
            ServerData data = mc.getCurrentServer();
            if (data != null && data.ip != null && !data.ip.isBlank()) {
                String ip = data.ip;
                if (ip.equals(lastRawIp) && lastScoped != null) {
                    return lastScoped;
                }
                String scoped = "server-" + sanitize(ip);
                lastRawIp = ip;
                lastScoped = scoped;
                return scoped;
            }
            if (mc.hasSingleplayerServer()) {
                return "singleplayer";
            }
            return "menu";
        } catch (Throwable t) {
            return "menu";
        }
    }

    private static String sanitize(String s) {
        String out = NON_SAFE.matcher(s.toLowerCase(Locale.ROOT)).replaceAll("_");
        return out.length() > 48 ? out.substring(0, 48) : out;
    }
}
