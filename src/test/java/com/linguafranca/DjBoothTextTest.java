package com.linguafranca;

import com.orqol.lang.Lang;
import java.util.List;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/** Exercises the same parser used by the in-game collector, including narrow two-letter tracks. */
public final class DjBoothTextTest {
    private DjBoothTextTest() {}

    private static void check(boolean result, String text) {
        if (!result) throw new AssertionError("DJ Booth: " + text);
    }

    private static String encode(String label, int base) {
        StringBuilder out = new StringBuilder();
        for (char c : label.toCharArray()) {
            if (c == ' ') out.append('\ue042');
            else out.append((char)(base + c - 33)).append('\ue030');
        }
        return out.toString();
    }

    public static void run() {
        var composer = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.parse("minecraft:dialogs/composer")));
        var pets = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.parse("minecraft:dialogs/pets")));
        var click = new ClickEvent.RunCommand("/test");
        var child = Component.literal(encode("Bass", 0xe200)).withStyle(Style.EMPTY.withClickEvent(click));
        var panel = Component.empty().setStyle(composer).append("\ue180").append(child);
        check(DjBoothText.isPanel(panel) && Lang.translateDialogComponent(panel) == panel
                && child.getStyle().getClickEvent() == click, "original grid, inherited font or click changed");
        check(!DjBoothText.isPanel(Component.literal("\ue180").setStyle(pets))
                && !DjBoothText.isPanel(Component.literal("\ue440\ue441").setStyle(composer))
                && !DjBoothText.isPanel(Component.literal("DJ Booth")), "wrong panel matched");
        check(DialogOverlay.translateComposerLabel("Kick") == null
                && DialogOverlay.translateComposerLabel("Clap") == null
                && !DialogOverlay.isTranslatableLabel("FX"), "drum or global guard changed");
        for (String s : List.of("Kick=底鼓", "Clap=拍手", "Hat=踩镲", "Bass=贝斯", "Pads=铺底",
                "Lead=主音", "Vox=人声", "FX=音效", "Lo-fi=低保真", "House=浩室", "Chiptune=芯片音乐",
                "Funk=放克", "EDM=电音", "Dubstep=回响贝斯", "Hip-Hop=嘻哈", "Swing=摇摆度",
                "Key=调性", "F min=F小调", "C# maj=C#大调", "Bb minor=Bb小调", "Tool=工具", "Note=音符",
                "Loop=循环", "End=终止", "Bar 1=第 1 小节", "Bar 12=第 12 小节", "On=开", "Off=关")) {
            String[] pair = s.split("=");
            for (int base : new int[]{0xe1a0, 0xe200, 0xe280, 0xe300, 0xe380}) {
                var seq = Component.literal(encode(pair[0], base)).setStyle(composer).getVisualOrderText();
                var spans = DialogOverlay.parseComposer(seq, (font, cp, bold) ->
                        cp == 0xe030 ? -1 : cp == 0xe042 ? 4 : 6).spans();
                check(spans.size() == 1 && pair[1].equals(DjBoothText.label(spans.getFirst().text())), s);
            }
        }
        for (String raw : List.of("C#5", "F4", "150", "Bar", "1-32", "My Bass Song", "By Alex", "/kick"))
            check(DjBoothText.label(raw) == null, raw);
        var help = Component.literal("DJ Booth").withColor(0xffffff)
                .append(Component.literal("\nPick a tool, then click the grid.").withColor(0xa7aeba));
        var zh = Lang.translateHoverTextCached(help);
        check(zh.getString().equals("DJ 台\n选择工具，再点击网格。")
                && zh.toFlatList().getLast().getStyle().getColor().getValue() == 0xa7aeba, "help text or colour");
        System.out.println("DJ Booth checks passed (28 labels x 5 strips, grid and hover)");
    }
}
