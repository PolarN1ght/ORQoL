package com.orqol.mixin;

import com.linguafranca.world.BookPageTranslator;
import java.util.List;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 翻译成书与讲台书页正文（{@link BookViewScreen} 及其子类 {@code LecternScreen}）：
 * <ul>
 *   <li>在 {@code visitText} 头部将当前页交由 {@link BookPageTranslator} 异步/同步翻译，
 *       保留原版无阴影黑墨水样式、颜色、点击事件（翻页/命令/链接）与 114px 标准折行；</li>
 *   <li>仅解析当前页，后台翻完后自动刷新 {@code cachedPageComponents}，无需关闭重开。</li>
 * </ul>
 */
@Mixin(BookViewScreen.class)
public abstract class BookViewScreenMixin extends Screen {
    @Shadow
    @Final
    private static Style PAGE_TEXT_STYLE;

    @Shadow
    private BookViewScreen.BookAccess bookAccess;

    @Shadow
    private int currentPage;

    @Shadow
    private List<FormattedCharSequence> cachedPageComponents;

    @Shadow
    private int cachedPage;

    @Shadow
    private Component pageMsg;

    @Shadow
    private Component getPageNumberMessage() { throw new AssertionError(); }

    @Shadow
    protected abstract int getNumPages();

    @Unique
    private BookViewScreen.BookAccess lingua$lastAccess;

    @Unique
    private int lingua$lastPage = -1;

    @Unique
    private String lingua$lastSig;

    @Unique
    private boolean lingua$lastEnabled;


    protected BookViewScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "visitText", at = @At("HEAD"), require = 0)
    private void lingua$translateBookPage(ActiveTextCollector collector, boolean clickableOnly, CallbackInfo ci) {
        try {
            boolean enabled = BookPageTranslator.enabled();
            if (!enabled) {
                if (this.lingua$lastEnabled) {
                    this.lingua$lastEnabled = false;
                    this.lingua$lastSig = null;
                    this.cachedPage = -1;
                }
                return;
            }
            this.lingua$lastEnabled = true;
            if (this.bookAccess == null || this.font == null) {
                return;
            }
            int pageIdx = this.currentPage;
            int total = this.getNumPages();
            if (pageIdx < 0 || pageIdx >= total) {
                return;
            }
            // Only the displayed page is eligible for translation.
            Component rawPage = this.bookAccess.getPage(pageIdx);
            BookPageTranslator.ResolvedPage resolved = BookPageTranslator.resolvePage(rawPage);
            if (resolved == null || !resolved.changed()) {
                if (this.lingua$lastSig != null) {
                    this.cachedPage = -1;
                    this.lingua$lastSig = null;
                }
                return;
            }
            if (this.cachedPage == pageIdx
                    && this.lingua$lastAccess == this.bookAccess
                    && this.lingua$lastPage == pageIdx
                    && resolved.signature().equals(this.lingua$lastSig)) {
                return;
            }
            Component merged = ComponentUtils.mergeStyles(resolved.component(), PAGE_TEXT_STYLE);
            this.cachedPageComponents = this.font.split(merged, 114);
            this.pageMsg = this.getPageNumberMessage();
            this.cachedPage = pageIdx;
            this.lingua$lastAccess = this.bookAccess;
            this.lingua$lastPage = pageIdx;
            this.lingua$lastSig = resolved.signature();
        } catch (Throwable t) {
            com.linguafranca.core.LogOnce.warn("mixin.bookview", "BookViewScreenMixin hook failed", t);
        }
    }
}
