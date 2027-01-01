package com.orqol.chat;

import com.google.common.collect.MapMaker;
import com.orqol.mixin.ChatComponentAccessor;
import java.util.List;
import java.util.Map;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;

/** Client thread only. History keeps the actual received message, including its signature and timestamp. */
public final class ChatTranslationRows {
    // Weak keys use identity, even for identical messages received in the same tick.
    // Values must never hold their key. Clearing or evicting history releases both.
    private static final Map<GuiMessage, GuiMessage> TRANSLATIONS = new MapMaker().weakKeys().makeMap();
    private static final Map<GuiMessage, Integer> INSERT_AT = new MapMaker().weakKeys().makeMap();

    private ChatTranslationRows() {}

    public static void attach(ChatComponentAccessor chat, GuiMessage source, GuiMessage translation) {
        if (TRANSLATIONS.putIfAbsent(source, translation) != null) return;
        List<GuiMessage.Line> rows = chat.orqol$trimmedMessages();
        // Newest first. The first matching row is the *last* wrapped line of the original.
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).parent() != source) continue;
            chat.orqol$logMessage(translation);
            insert(chat, source, translation, i);
            return;
        }
        // Hidden or removed. Only redisplaying this exact source can bring back its translation.
    }

    /** Vanilla rewraps history on resize, filtering, deletion and state restore. */
    public static void restore(ChatComponentAccessor chat, GuiMessage source) {
        GuiMessage translation = TRANSLATIONS.get(source);
        if (translation != null) insert(chat, source, translation, 0);

        // At the history limit vanilla can evict the last original row but leave its translation.
        List<GuiMessage.Line> rows = chat.orqol$trimmedMessages();
        if (rows.isEmpty()) return;
        GuiMessage oldest = rows.getLast().parent();
        if (oldest.source() == GuiMessageSource.SYSTEM_CLIENT && INSERT_AT.containsKey(oldest)) {
            while (!rows.isEmpty() && rows.getLast().parent() == oldest) rows.removeLast();
        }
    }

    /** Each wrapped row goes to the same index, just like vanilla's addFirst at index zero. */
    public static int insertionIndex(GuiMessage parent) {
        return parent.source() == GuiMessageSource.PLAYER ? 0 : INSERT_AT.getOrDefault(parent, 0);
    }

    /** Replace only this unsigned server page. Do not replay, log, or reflow adjacent chat. */
    public static void replaceExhibit(ChatComponentAccessor chat, List<GuiMessage> history, GuiMessage source,
                                      net.minecraft.network.chat.Component content) {
        if (source.source() != GuiMessageSource.SYSTEM_SERVER || source.signature() != null) return;
        int slot = 0;
        while (slot < history.size() && history.get(slot) != source) slot++;
        if (slot == history.size()) return; // Cleared, evicted, or already replaced.
        var display = new GuiMessage(source.addedTime(), content, null, source.source(), source.tag());
        history.set(slot, display);
        var rows = chat.orqol$trimmedMessages();
        int start = 0;
        while (start < rows.size() && rows.get(start).parent() != source) start++;
        if (start == rows.size()) return; // Filtered out. A future rewrap will read the updated history.
        int end = start + 1;
        while (end < rows.size() && rows.get(end).parent() == source) end++;
        int scroll = chat.orqol$scrollPosition();
        int count = rows.size();
        rows.subList(start, end).clear();
        INSERT_AT.put(display, start);
        chat.orqol$scrollPosition(0);
        try {
            chat.orqol$displayMessage(display);
        } finally {
            INSERT_AT.remove(display);
            int delta = rows.size() - count;
            chat.orqol$scrollPosition(scroll >= end ? Math.max(start, scroll + delta) : scroll);
        }
    }

    private static void insert(ChatComponentAccessor chat, GuiMessage source, GuiMessage translation, int index) {
        List<GuiMessage.Line> rows = chat.orqol$trimmedMessages();
        // Refresh the pair's fade timer together without changing signed history or rewrapping the original.
        GuiMessage display = new GuiMessage(translation.addedTime(), source.content(), source.signature(),
                source.source(), source.tag());
        for (int i = index; i < rows.size() && rows.get(i).parent() == source; i++) {
            GuiMessage.Line row = rows.get(i);
            rows.set(i, new GuiMessage.Line(display, row.content(), row.endOfEntry()));
        }

        // Let vanilla wrap just the new text and apply the installed history limit. An insertion
        // above the scrolled viewport must not trigger vanilla's "new text below" scroll adjustment.
        int scroll = chat.orqol$scrollPosition();
        boolean above = scroll > 0 && index > scroll;
        INSERT_AT.put(translation, index);
        if (above) chat.orqol$scrollPosition(0);
        try {
            chat.orqol$displayMessage(translation);
        } finally {
            if (above) chat.orqol$scrollPosition(scroll);
        }
    }
}
