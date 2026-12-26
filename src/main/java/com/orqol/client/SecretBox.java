package com.orqol.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

public final class SecretBox extends EditBox {
    private boolean shown;

    public SecretBox(Font font, int x, int y, int width, int height, Component label) {
        super(font, x, y, width, height, label);
        addFormatter((text, offset) -> FormattedCharSequence.forward(
                shown ? text : "*".repeat(text.length()), Style.EMPTY));
    }

    public boolean toggle() { return shown = !shown; }

    @Override protected MutableComponent createNarrationMessage() {
        return Component.literal(getValue().isBlank() ? "API Key 未填写" : "API Key 已填写");
    }
}
