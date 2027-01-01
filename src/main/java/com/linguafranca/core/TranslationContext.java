package com.linguafranca.core;

import java.util.concurrent.ExecutorService;

/**
 * 单次翻译请求的显式上下文（取代散落在 {@code TextTranslator} 与 {@code LoreParagraphTranslator} 中的隐式 {@code ThreadLocal}）：
 * <ul>
 *   <li>显式携带调度车道（tooltip / hud / world / 默认），消除跨调用串车道；</li>
 *   <li>显式标记是否来自外部模组显式 UI 调用（绕过 Wynntils 自动抑制与玩家名启发式）；</li>
 *   <li>通过 {@link #markPending()} / {@link Outcome} 显式回传在途状态，杜绝隐式全局标志互相覆盖。</li>
 * </ul>
 */
public final class TranslationContext {
    private final ExecutorService lane;
    private final boolean explicitUi;
    private final boolean bypassSuppression;
    private boolean sawPending;

    private TranslationContext(ExecutorService lane, boolean explicitUi, boolean bypassSuppression) {
        this.lane = lane;
        this.explicitUi = explicitUi;
        this.bypassSuppression = bypassSuppression;
    }

    public static TranslationContext normal() {
        return new TranslationContext(null, false, false);
    }

    public static TranslationContext normal(ExecutorService lane) {
        return new TranslationContext(lane, false, false);
    }

    public static TranslationContext explicitUi(ExecutorService lane) {
        return new TranslationContext(lane, true, true);
    }

    public ExecutorService lane() {
        return lane;
    }

    public boolean isExplicitUi() {
        return explicitUi;
    }

    public boolean bypassSuppression() {
        return bypassSuppression;
    }

    public void markPending() {
        this.sawPending = true;
    }

    public boolean sawPending() {
        return sawPending;
    }

    /** 带在途标记的不可变翻译结果。 */
    public record Outcome<T>(T value, boolean pending) {
        public static <T> Outcome<T> ready(T value) {
            return new Outcome<>(value, false);
        }

        public static <T> Outcome<T> of(T value, boolean pending) {
            return new Outcome<>(value, pending);
        }
    }
}
