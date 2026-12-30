package com.orqol.chat;

import com.orqol.mixin.ChatComponentAccessor;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/** Simulate vanilla's newest-first row storage, wrapping, trimming and scroll adjustment. */
public final class ChatTranslationRowsSelfTest implements ChatComponentAccessor {
    private final List<GuiMessage.Line> rows = new ArrayList<>();
    private int limit = 100, scroll, wrapped, logged;

    public List<GuiMessage.Line> orqol$trimmedMessages() { return rows; }
    public int orqol$scrollPosition() { return scroll; }
    public void orqol$scrollPosition(int index) { scroll = index; }
    public void orqol$logMessage(GuiMessage message) { logged++; }

    public void orqol$displayMessage(GuiMessage message) {
        wrapped++;
        String[] lines = message.content().getString().split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (scroll > 0) scroll++;
            rows.add(ChatTranslationRows.insertionIndex(message), new GuiMessage.Line(message,
                    FormattedCharSequence.forward(lines[i], Style.EMPTY), i == lines.length - 1));
        }
        while (rows.size() > limit) rows.removeLast();
        ChatTranslationRows.restore(this, message);
    }

    private static GuiMessage message(String text, boolean local) {
        return new GuiMessage(local ? 230 : 1, Component.literal(text), null,
                local ? GuiMessageSource.SYSTEM_CLIENT : GuiMessageSource.PLAYER, null);
    }

    private void expect(String... expected) {
        var actual = new ArrayList<String>();
        for (var row : rows.reversed()) {
            var text = new StringBuilder();
            row.content().accept((i, style, cp) -> { text.appendCodePoint(cp); return true; });
            actual.add(text.toString());
        }
        if (!actual.equals(List.of(expected))) throw new AssertionError("unexpected chat rows " + actual);
    }

    public static void main(String[] args) { run(); }

    public static void run() {
        var chat = new ChatTranslationRowsSelfTest();
        var a = message("A\ncontinued", false);
        var b = message("B", false);
        var ta = message("甲\n续", true);
        var tb = message("乙", true);
        chat.orqol$displayMessage(a);
        chat.orqol$displayMessage(b);
        chat.orqol$displayMessage(message("notice", true));
        chat.scroll = 1;
        ChatTranslationRows.attach(chat, b, tb);
        chat.expect("A", "continued", "B", "乙", "notice");
        ChatTranslationRows.attach(chat, a, ta);
        ChatTranslationRows.attach(chat, a, ta);
        chat.expect("A", "continued", "甲", "续", "B", "乙", "notice");
        if (chat.scroll != 2 || chat.wrapped != 5 || chat.logged != 2 || chat.rows.getLast().addedTime() != 230)
            throw new AssertionError("unexpected scroll, wrapping, logging or fade time");

        chat.rows.clear();
        chat.scroll = 0;
        chat.orqol$displayMessage(a);
        chat.orqol$displayMessage(b);
        chat.expect("A", "continued", "甲", "续", "B", "乙");
        if (chat.logged != 2) throw new AssertionError("rewrap logged duplicate translations");

        chat.rows.clear();
        var same = message("B", false);
        chat.orqol$displayMessage(same);
        ChatTranslationRows.attach(chat, message("B", false), message("gone", true));
        chat.expect("B");
        chat.orqol$displayMessage(b);
        ChatTranslationRows.attach(chat, same, message("also B", true));
        chat.expect("B", "also B", "B", "乙");
        chat.limit = 4;
        chat.orqol$displayMessage(message("C", false));
        chat.expect("B", "乙", "C");

        chat.rows.clear();
        var oldest = message("oldest", false);
        chat.orqol$displayMessage(oldest);
        for (String next : List.of("one", "two", "three")) chat.orqol$displayMessage(message(next, false));
        ChatTranslationRows.attach(chat, oldest, message("late\nreply", true));
        chat.expect("one", "two", "three");
        System.out.println("Chat row checks passed: order, scroll, wrapping, expiry, identity and history limit");
    }
}
