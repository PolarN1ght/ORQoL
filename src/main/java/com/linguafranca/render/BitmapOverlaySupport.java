package com.linguafranca.render;

import com.linguafranca.mixin.WynnDialogueTextRendererAccessor;
import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * 统一位图字体零偏移覆写基础引擎（供 ActionBar / BossBar / Dialog / MenuNote / Title / Toast / BlockTooltip 共用）：
 * <ul>
 *   <li>集中封装 {@link DepthGuard} 重入守卫、{@code minecraft:*} / {@code generated:raised_fonts/<offset>/minecraft/*}
 *       路径与抬升偏移解析；</li>
 *   <li>集中封装透明槽位遮罩（{@link #maskSlots}）与字形 advance 测量（{@link LiveAdvanceLookup}），
 *       将所有通用界面覆写与 {@code dialogue.WynnDialogue*} 历史包彻底解耦。</li>
 * </ul>
 */
public final class BitmapOverlaySupport {
    public static final FontDescription DEFAULT_FONT =
            new FontDescription.Resource(Identifier.withDefaultNamespace("default"));
    public static final int VANILLA_ASCENT = 7;
    public static final int ZERO_WIDTH_NON_JOINER = 0x200C;
    public static final int OR_NEG_ONE = 0xC1FA;
    private static final String MASK_INSERTION = "translate_allinone:wynn_dialogue_inline_mask";

    private static final String RAISED_PREFIX = "raised_fonts/";
    private static final String RAISED_MC_INFIX = "/minecraft/";
    private static final Pattern CLOCK_LIKE =
            Pattern.compile("^\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s*[AP]M)?$", Pattern.CASE_INSENSITIVE);

    private BitmapOverlaySupport() {
    }

    /** 统一字形宽度查询接口（测试可注入轻量 lambda，运行时由 {@link LiveAdvanceLookup} 实现）。 */
    @FunctionalInterface
    public interface AdvanceLookup {
        float advance(FontDescription font, int codePoint, boolean bold);
    }

    /** 线程安全有界引用缓存（按 FIFO 逐条淘汰最旧槽位，支持缓存 null 结果，替代各 Overlay 重复手写的 IdentityHashMap + clear()）。 */
    public static final class BoundedIdentityCache<K, V> {
        private static final Object NULL_SENTINEL = new Object();
        private final int maxEntries;
        private final Map<K, Object> map = new IdentityHashMap<>();
        private final ArrayDeque<K> order = new ArrayDeque<>();

        public BoundedIdentityCache(int maxEntries) {
            this.maxEntries = Math.max(1, maxEntries);
        }

        public synchronized boolean containsKey(K key) {
            return map.containsKey(key);
        }

        @SuppressWarnings("unchecked")
        public synchronized V get(K key) {
            Object raw = map.get(key);
            return raw == NULL_SENTINEL ? null : (V) raw;
        }

        public synchronized void put(K key, V value) {
            if (key == null) {
                return;
            }
            Object wrapped = value == null ? NULL_SENTINEL : value;
            if (!map.containsKey(key)) {
                order.addLast(key);
                while (order.size() > maxEntries) {
                    K oldest = order.pollFirst();
                    if (oldest != null) {
                        map.remove(oldest);
                    }
                }
            }
            map.put(key, wrapped);
        }

        public synchronized void clear() {
            map.clear();
            order.clear();
        }
    }

    /** 快速检查组件是否包含满足指定 ascent 判定函数的自定义字体。 */
    public static boolean containsMatchingFont(Component component, ToIntFunction<FontDescription> ascentFn) {
        if (component == null) {
            return false;
        }
        boolean[] found = {false};
        component.visit((style, part) -> {
            if (part != null && !part.isEmpty()
                    && ascentFn.applyAsInt(style == null ? null : style.getFont()) != Integer.MIN_VALUE) {
                found[0] = true;
                return Optional.of(Boolean.TRUE);
            }
            return Optional.empty();
        }, Style.EMPTY);
        return found[0];
    }

    /** 快速检查 {@link FormattedCharSequence} 是否包含满足指定 ascent 判定函数的自定义字体。 */
    public static boolean containsMatchingFont(FormattedCharSequence seq, ToIntFunction<FontDescription> ascentFn) {
        if (seq == null) {
            return false;
        }
        boolean[] found = {false};
        seq.accept((index, style, cp) -> {
            if (ascentFn.applyAsInt(style == null ? null : style.getFont()) != Integer.MIN_VALUE) {
                found[0] = true;
                return false;
            }
            return true;
        });
        return found[0];
    }

    /** 是否为时钟/倒计时数字串（如 09:36 AM / 12:30）。 */
    public static boolean isClockLike(String text) {
        return text != null && CLOCK_LIKE.matcher(text).matches();
    }

    /** 是否包含至少 {@code minRun} 个连续 ASCII 字母。 */
    public static boolean hasAsciiLetterRun(String text, int minRun) {
        if (text == null || text.length() < minRun) {
            return false;
        }
        int run = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                if (++run >= minRun) {
                    return true;
                }
            } else {
                run = 0;
            }
        }
        return false;
    }

    /** 轻量可复用的线程本地重入深度守卫，替代各 Overlay 重复编写的 {@code ThreadLocal<Integer>} 模板代码。 */
    public static final class DepthGuard {
        private final ThreadLocal<Integer> depth = ThreadLocal.withInitial(() -> 0);

        public void enter() {
            depth.set(depth.get() + 1);
        }

        public void exit() {
            int cur = depth.get();
            depth.set(cur > 1 ? cur - 1 : 0);
        }

        public void reset() {
            depth.set(0);
        }

        public boolean isActive() {
            return depth.get() > 0;
        }
    }

    /** 解析后的原版字体或 {@code generated:raised_fonts/<offset>/minecraft/<path>}。 */
    public record ResolvedFont(String basePath, int raiseOffset) {
    }

    /**
     * 解析 {@code minecraft:<path>} 或 {@code generated:raised_fonts/<offset>/minecraft/<path>}；
     * 非上述命名空间或无效格式返回 {@code null}。
     */
    public static ResolvedFont resolveMinecraftOrRaisedFont(FontDescription font) {
        if (font == null || font.equals(FontDescription.DEFAULT)) {
            return new ResolvedFont("default", 0);
        }
        if (!(font instanceof FontDescription.Resource res)) {
            return null;
        }
        Identifier id = res.id();
        if (id == null) {
            return null;
        }
        String ns = id.getNamespace();
        String path = id.getPath();
        if ("minecraft".equals(ns)) {
            return new ResolvedFont(path, 0);
        }
        if ("generated".equals(ns) && path.startsWith(RAISED_PREFIX)) {
            int infix = path.indexOf(RAISED_MC_INFIX, RAISED_PREFIX.length());
            if (infix < 0) {
                return null;
            }
            try {
                int offset = Integer.parseInt(path.substring(RAISED_PREFIX.length(), infix));
                return new ResolvedFont(path.substring(infix + RAISED_MC_INFIX.length()), offset);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /** 返回携带透明占位掩码的样式（由 render 引擎原生拥有，彻底消除对 dialogue 历史包的反向依赖）。 */
    public static Style maskStyle(Style style) {
        return com.orqol.lang.TextMask.mask(style == null ? Style.EMPTY : style);
    }

    public static boolean isMaskedStyle(Style style) {
        return com.orqol.lang.TextMask.isMasked(style);
    }

    public static FormattedCharSequence maskSlots(FormattedCharSequence origSeq, BitSet maskBits) {
        return sink -> {
            int[] slot = {0};
            return origSeq.accept((index, style, cp) -> {
                int cur = slot[0]++;
                Style out = maskBits.get(cur) ? maskStyle(style) : style;
                return sink.accept(index, out, cp);
            });
        };
    }

    /** 按画家顺序分段截取并掩码槽位（{@code [lo, hi)} 之外及 {@code maskedSlots} 全部隐藏但保留 advance 推进）。 */
    public static FormattedCharSequence sliceMasked(
            FormattedCharSequence origSeq, BitSet maskedSlots, int lo, int hi) {
        return sink -> {
            int[] slot = {0};
            return origSeq.accept((index, style, cp) -> {
                int cur = slot[0]++;
                if (cur >= hi) {
                    return false;
                }
                Style out = (cur < lo || maskedSlots.get(cur)) ? maskStyle(style) : style;
                return sink.accept(index, out, cp);
            });
        };
    }

    /** 获取当前字体的底层 {@link Font.Provider}（集中收口 Accessor 调用）。 */
    public static Font.Provider glyphProvider(Font font) {
        if (font == null) {
            return null;
        }
        return ((WynnDialogueTextRendererAccessor) (Object) font).lingua$getGlyphsProvider();
    }

    /** 基于 {@link Font.Provider} 带字体缓存的字形 advance 测量器。 */
    public static final class LiveAdvanceLookup implements AdvanceLookup {
        private final Font.Provider provider;
        private final Map<FontDescription, GlyphSource> sources = new HashMap<>();

        public LiveAdvanceLookup(Font.Provider provider) {
            this.provider = provider;
        }

        @Override
        public float advance(FontDescription font, int codePoint, boolean bold) {
            FontDescription key = font == null ? DEFAULT_FONT : font;
            GlyphSource src = sources.computeIfAbsent(key, provider::glyphs);
            BakedGlyph glyph = src == null ? null : src.getGlyph(codePoint);
            return glyph == null ? 0.0f : glyph.info().getAdvance(bold);
        }
    }
}
