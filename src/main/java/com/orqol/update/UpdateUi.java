package com.orqol.update;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

final class UpdateUi {
    enum Phase { DOWNLOAD, VERIFY, READY, FAILED }
    private final CountDownLatch shown = new CountDownLatch(1);
    private String from;
    private volatile Release target;
    private volatile int received;
    private volatile String notes = "正在读取更新日志…";
    private volatile Phase phase = Phase.DOWNLOAD;
    private boolean opened, notified;

    void register() {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (target == null || !mc.isGameLoadFinished() || mc.gui.overlay() != null) return;
            Screen screen = mc.gui.screen();
            if (!opened && mc.level == null && screen != null &&
                (screen instanceof TitleScreen || screen.getClass().getName().equals("com.orqol.gui.BeyondTitleScreen"))) {
                opened = true;
                mc.gui.setScreen(new Notice(screen));
                shown.countDown();
            }
            if (!notified && (phase == Phase.READY || phase == Phase.FAILED) &&
                (opened || mc.level != null)) {
                notified = true;
                if (!(mc.gui.screen() instanceof Notice)) {
                    opened = true;
                    SystemToast.add(mc.gui.toastManager(), new SystemToast.SystemToastId(10000L),
                        Component.literal("OR+ " + target.version()),
                        Component.literal(phase == Phase.READY ? "下载完成，重启游戏后生效" : "更新失败，已保留当前版本"));
                }
            }
        });
    }

    // Only the network worker waits. Slow startup or a custom menu cannot stall the check.
    void announce(String current, Release release, ReleaseSources.Site source) throws InterruptedException {
        from = current;
        target = release;
        Thread.ofPlatform().daemon(true).name("ORPlus release notes").start(() ->
            notes = ReleaseNotes.read(release.version(), source));
        shown.await(25, TimeUnit.SECONDS);
    }
    void progress(int bytes) { received = bytes; }
    void status(Phase value) { phase = value; }

    private final class Notice extends Screen {
        private final Screen parent;
        private int left, top, wide, tall, rows, page;
        private String rendered;
        private List<FormattedCharSequence> lines;
        private Button prev, next, close;
        Notice(Screen parent) {
            super(Component.literal("OR+ 版本更新"));
            this.parent = parent;
        }
        @Override protected void init() {
            wide = Math.min(436, width - 20);
            tall = Math.min(320, height - 16);
            left = (width - wide) / 2;
            top = (height - tall) / 2;
            rows = Math.max(1, (tall - 144) / 12);
            rendered = null;
            int y = top + tall - 32;
            prev = addRenderableWidget(Button.builder(Component.literal("上一页"), b -> page--)
                .bounds(left + 14, y, 52, 20).build());
            next = addRenderableWidget(Button.builder(Component.literal("下一页"), b -> page++)
                .bounds(left + 116, y, 52, 20).build());
            close = addRenderableWidget(Button.builder(Component.literal("后台下载"), b -> onClose())
                .bounds(left + wide - 110, y, 96, 20).build());
        }
        @Override public void onClose() { minecraft.gui.setScreen(parent); }
        @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            String current = notes;
            if (!current.equals(rendered)) {
                rendered = current;
                lines = current.lines().flatMap(line ->
                    font.split(Component.literal(line), wide - 32).stream()).toList();
            }
            int pages = Math.max(1, (lines.size() + rows - 1) / rows);
            page = Math.clamp(page, 0, pages - 1);
            prev.active = page > 0;
            next.active = page + 1 < pages;
            prev.visible = next.visible = pages > 1;
            int x = left + 16, right = left + wide - 16, bottom = top + tall;
            int value = received;
            Phase state = phase;
            int accent = state == Phase.FAILED ? 0xffff9985 : 0xff79e6c2;
            g.fill(left, top, left + wide, bottom, 0xfa111c29);
            g.fill(left, top, left + wide, top + 2, accent);
            g.text(font, "OR+    /    版本更新", x, top + 15, accent, false);
            String versions = from + "  →  " + target.version();
            g.text(font, versions, right - font.width(versions), top + 15, 0xfff6faff, false);
            g.fill(x, top + 35, right, top + 36, 0xff344654);
            g.text(font, "更新日志", x, top + 46, 0xfff6faff, false);
            for (int i = 0; i < rows && page * rows + i < lines.size(); ++i)
                g.text(font, lines.get(page * rows + i), x, top + 64 + 12 * i, 0xffc8d7e5, false);
            String label = switch (state) {
                case DOWNLOAD -> String.format(Locale.ROOT, "正在下载  %d%%     %.2f / %.2f MiB",
                    value * 100L / target.size(), value / 1048576.0, target.size() / 1048576.0);
                case VERIFY -> "正在校验下载文件…";
                case READY -> "下载完成并通过校验，正常退出并重启游戏后生效";
                case FAILED -> "更新失败，已保留当前版本，下次启动将重试";
            };
            g.text(font, label, x, bottom - 69, accent, false);
            g.fill(x, bottom - 51, right, bottom - 47, 0xff344654);
            g.fill(x, bottom - 51, x + (int)((right - x) * (long)value / target.size()), bottom - 47, accent);
            if (pages > 1) {
                String index = (page + 1) + " / " + pages;
                g.text(font, index, left + 91 - font.width(index) / 2, bottom - 26, 0xffc8d7e5, false);
            }
            close.setMessage(Component.literal(switch (state) {
                case DOWNLOAD -> "后台下载";
                case VERIFY -> "后台校验";
                case READY -> "稍后重启";
                case FAILED -> "关闭";
            }));
            super.extractRenderState(g, mx, my, delta);
        }
    }
}
