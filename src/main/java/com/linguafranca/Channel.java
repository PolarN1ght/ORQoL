package com.linguafranca;

import java.util.ArrayList;
import java.util.List;

/**
 * 翻译来源通道。缓存本身只存“英文 → 中文”，没有来源；这里在调用接缝上打标，
 * 由 TranslationCache 另存一份 provenance 旁路文件，供“只把界面/物品文本合入本体”筛选。
 */
public enum Channel {
    UNKNOWN(0, "unknown"),
    CHAT(1 << 0, "chat"),
    ITEM_NAME(1 << 1, "item_name"),
    ITEM_LORE(1 << 2, "item_lore"),
    TOOLTIP(1 << 3, "tooltip"),
    HUD(1 << 4, "hud"),
    BOSS_BAR(1 << 5, "boss_bar"),
    TOAST(1 << 6, "toast"),
    SIGN(1 << 7, "sign"),
    WORLD(1 << 8, "world"),
    UI(1 << 9, "ui"),
    OUTBOUND(1 << 10, "outbound");

    public final int mask;
    public final String id;

    Channel(int mask, String id) {
        this.mask = mask;
        this.id = id;
    }

    /** 位掩码转成可读字符串，例如 {@code chat|ui}；0 为 unknown。 */
    public static String names(int mask) {
        if (mask == 0) {
            return UNKNOWN.id;
        }
        List<String> out = new ArrayList<>();
        for (Channel c : values()) {
            if (c != UNKNOWN && (mask & c.mask) != 0) {
                out.add(c.id);
            }
        }
        return out.isEmpty() ? UNKNOWN.id : String.join("|", out);
    }

    /** 是否属于“界面/物品”侧，可参与合入本体。聊天和出站单独排除。 */
    public static boolean interfaceMask(int mask) {
        int ui = ITEM_NAME.mask | ITEM_LORE.mask | TOOLTIP.mask | HUD.mask
                | BOSS_BAR.mask | TOAST.mask | SIGN.mask | WORLD.mask | UI.mask;
        return (mask & ui) != 0;
    }

    /** 只被聊天/出站命中，没有界面侧通道。 */
    public static boolean chatOnlyMask(int mask) {
        int chat = CHAT.mask | OUTBOUND.mask;
        return (mask & chat) != 0 && !interfaceMask(mask);
    }
}
