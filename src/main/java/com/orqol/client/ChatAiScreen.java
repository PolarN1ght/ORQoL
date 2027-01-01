package com.orqol.client;

import com.orqol.gui.MenuText;
import com.orqol.gui.RealmsScreen;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import com.orqol.lang.MyMemory;
import com.orqol.lang.FreeService;
import com.orqol.config.OrqolConfig.TranslationMode;
import com.orqol.lang.TranslationApi;
import com.orqol.lang.TranslationApi.Provider;
import com.orqol.lingua.LinguaPort;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.net.URI;
import java.util.concurrent.CompletableFuture;

/** Draft survives resize and link confirmation. Only Save commits the three fields. */
public final class ChatAiScreen extends RealmsScreen {
    private final Screen parent;
    private Provider provider;
    private TranslationMode mode;
    private FreeService freeService;
    private String freeKey;
    private boolean groqConfirmed;
    private String url, model, key, status = "";
    private boolean advanced, testing;
    private int left, top, span, keyY, actions, revision;
    private Button testButton, providerButton, linkButton;
    private SecretBox secret;

    public ChatAiScreen(Screen parent) {
        super(Component.literal("翻译接口"));
        this.parent = parent;
        var c = OrqolConfig.get();
        mode = c.selectedMode();
        loadFree(c.freeService == null ? FreeService.MYMEMORY : c.freeService);
        var api = new TranslationApi(c.chatAiEndpoint, c.chatAiModel, c.chatAiApiKey);
        url = api.endpoint();
        model = api.model();
        key = api.key();
        provider = Provider.of(url);
        advanced = provider == Provider.CUSTOM || provider == Provider.QWEN || model.isBlank()
                || !url.equals(TranslationApi.normalize(provider.base)) || !model.equals(provider.model);
    }

    private Button button(int x, int y, int w, String label, Button.OnPress onPress) {
        return addRenderableWidget(Button.builder(Component.literal(MenuText.tr(label)), onPress).bounds(x,y,w,20).build());
    }

    private void change() {
        revision++;
        status = "";
    }

    private void cycle(int step) {
        Provider[] all = Provider.values();
        provider = all[Math.floorMod(provider.ordinal() + step, all.length)];
        url = provider.base;
        model = provider.model;
        key = "";
        advanced = provider == Provider.CUSTOM || provider == Provider.QWEN || model.isEmpty();
        change();
        rebuildWidgets();
    }

    private void loadFree(FreeService service) {
        freeService = service;
        freeKey = OrqolConfig.get().freeKey(service);
        groqConfirmed = service == FreeService.GROQ && !freeKey.isEmpty();
    }

    private void cycleFree(int step) {
        var options = FreeService.values();
        loadFree(options[Math.floorMod(freeService.ordinal()+step, options.length)]);
        change();
        rebuildWidgets();
    }

    private void freeControls() {
        int y = top + 26;
        button(left, y, 24, "<", b -> cycleFree(-1));
        button(left+27, y, span-54, MenuText.pick("备选 · ", "Fallback · ") + freeService.title, b -> cycleFree(1))
                .setTooltip(Tooltip.create(Component.literal(MenuText.tr(freeService.hint) + "\n" + MenuText.tr("切换服务商会丢弃未保存的密钥，每家密钥单独保存。"))));
        button(left+span-24, y, 24, ">", b -> cycleFree(1));
        if (freeService == FreeService.MYMEMORY) {
            button(left+(span-112)/2, top+108, 112, MenuText.pick("备选服务条款", "Fallback terms"),
                    ConfirmLinkScreen.confirmLink(this, URI.create(freeService.link)));
            actions = top+152;
        } else {
            secret = new SecretBox(font, left, top+88, span-48, 20, Component.literal("API Key"));
            secret.setMaxLength(512);
            secret.setValue(freeKey);
            secret.setHint(Component.literal(MenuText.tr(OrqolConfig.get().freeKey(freeService).isEmpty() ? "粘贴本平台 API Key" : "保存后移除密钥，改用本地翻译")));
            secret.setResponder(v -> {
                freeKey = v;
                change();
                if (freeService == FreeService.GROQ) {
                    groqConfirmed = false;
                    confirmPlan.setMessage(planLabel());
                }
            });
            addRenderableWidget(secret);
            button(left+span-45, top+88, 45, "显示",
                    b -> b.setMessage(Component.literal(MenuText.tr(secret.toggle() ? "隐藏" : "显示"))));
            boolean groq = freeService == FreeService.GROQ;
            button(left, top+113, groq ? 105 : span, "注册 / 获取密钥",
                    ConfirmLinkScreen.confirmLink(this, URI.create(freeService.link)));
            if (groq) confirmPlan = button(left+110, top+113, span-110, planLabel().getString(), b -> {
                groqConfirmed = !groqConfirmed;
                b.setMessage(planLabel());
                change();
            });
            actions = top+184;
        }
        footer();
    }

    private Button confirmPlan;
    private Component planLabel() {
        return Component.literal((groqConfirmed ? "[x] " : "[ ] ") + MenuText.tr("我使用 Free 套餐"));
    }

    private boolean checkFree(boolean test) {
        if (freeService == FreeService.MYMEMORY) return true;
        if (!test && freeKey.isBlank() && !OrqolConfig.get().freeKey(freeService).isBlank()) return true;
        status = freeService.api(freeKey).problem();
        if (!status.isEmpty()) return false;
        if (freeService == FreeService.GROQ && !groqConfirmed) {
            status = "请先确认此密钥属于 Free 套餐";
            return false;
        }
        return true;
    }

    private String console() {
        return switch (provider) {
            case DEEPSEEK -> "https://platform.deepseek.com/api_keys";
            case QWEN -> "https://bailian.console.aliyun.com/";
            case ARK -> "https://console.volcengine.com/ark";
            case GLM -> "https://open.bigmodel.cn/";
            case KIMI -> "https://platform.kimi.com/";
            case SILICON -> "https://cloud.siliconflow.cn/";
            case BAIDU -> "https://console.bce.baidu.com/qianfan/";
            case CUSTOM -> "";
        };
    }

    private EditBox field(int y, String value, String label, int size) {
        EditBox box = new EditBox(font, left, y, span, 20, Component.literal(MenuText.tr(label)));
        box.setMaxLength(size);
        box.setValue(value);
        return addRenderableWidget(box);
    }

    @Override protected void init() {
        span = Math.min(354, width - 24);
        left = (width - span) / 2;
        boolean personal = mode == TranslationMode.PERSONAL;
        int size = mode == TranslationMode.FREE ? (freeService == FreeService.MYMEMORY ? 174 : 206)
                : personal && advanced ? 226 : 158;
        top = Math.max(3, (height - size) / 2);
        int tab = (span - 8) / 3;
        for (var m : TranslationMode.values()) {
            String label = switch (m) {
                case LOCAL -> "仅本地";
                case FREE -> "免费在线";
                case PERSONAL -> "个人 API";
            };
            button(left + m.ordinal() * (tab+4), top, tab, label, b -> {
                mode = m;
                change();
                rebuildWidgets();
            }).active = mode != m;
        }
        if (mode == TranslationMode.FREE) {
            freeControls();
            return;
        }
        if (!personal) {
            actions = top + 137;
            footer();
            return;
        }
        int y = top + 26;
        button(left, y, 24, "<", b -> cycle(-1));
        providerButton = button(left+27, y, span-54, provider.title, b -> cycle(1));
        providerButton.setTooltip(Tooltip.create(Component.literal(MenuText.tr("切换服务商会清空当前输入的密钥"))));
        button(left+span-24, y, 24, ">", b -> cycle(1));
        y += 24;
        int extra = console().isEmpty() ? 0 : 84;
        button(left, y, span-extra, advanced ? "收起高级设置" : "高级设置", b -> {
            advanced = !advanced;
            rebuildWidgets();
        });
        linkButton = null;
        if (extra > 0) linkButton = button(left+span-80, y, 80, "获取密钥", ConfirmLinkScreen.confirmLink(this, URI.create(console())));
        y += 34;
        if (advanced) {
            EditBox address = field(y, url, "接口地址", 512);
            address.setHint(Component.literal(MenuText.tr("粘贴 Base URL 或完整对话接口地址")));
            address.setResponder(v -> {
                boolean reset = !key.isBlank() && !TranslationApi.sameOrigin(url, v);
                url = v;
                change();
                if (provider != Provider.CUSTOM && TranslationApi.validUrl(v) && Provider.of(v) != provider) {
                    provider = Provider.CUSTOM;
                    providerButton.setMessage(Component.literal(MenuText.tr(provider.title)));
                    if (linkButton != null) linkButton.active = false;
                }
                if (reset) {
                    secret.setValue("");
                    status = "地址已切换，请重新填写密钥";
                }
            });
            EditBox name = field(y+34, model, "模型 ID", 128);
            name.setHint(Component.literal(MenuText.tr("填写控制台中的模型或接入点 ID")));
            name.setResponder(v -> { model = v; change(); });
            y += 68;
        }
        keyY = y;
        secret = new SecretBox(font, left, y, span-48, 20, Component.literal("API Key"));
        secret.setMaxLength(512);
        secret.setValue(key);
        secret.setHint(Component.literal(MenuText.tr("粘贴 API Key，留空仅用本地翻译")));
        secret.setResponder(v -> { key = v; change(); });
        addRenderableWidget(secret);
        button(left+span-45, y, 45, "显示", b -> b.setMessage(Component.literal(MenuText.tr(secret.toggle() ? "隐藏" : "显示"))));
        actions = y + 53;
        footer();
    }

    private void footer() {
        int w = (span - 8) / 3;
        button(left, actions, w, "保存", b -> save());
        testButton = button(left+w+4, actions, w, "测试翻译", b -> test());
        testButton.active = !testing && mode != TranslationMode.LOCAL;
        testButton.setTooltip(Tooltip.create(Component.literal(MenuText.tr(mode == TranslationMode.LOCAL ? "本地模式不联网" : "仅发送 Diamond sword 测试，消耗额度，不保存设置。"))));
        button(left+2*w+8, actions, span-2*w-8, "取消", b -> onClose());
    }

    private TranslationApi draft() {
        var api = new TranslationApi(url, model, key);
        if (!api.problem().isEmpty()) {
            status = api.problem();
            if (!advanced && (!TranslationApi.validUrl(url) || model.isBlank())) {
                advanced = true;
                rebuildWidgets();
            }
            return null;
        }
        return api;
    }

    private void test() {
        if (testing || mode == TranslationMode.LOCAL) return;
        if (OrqolConfig.get().safeMode) { status = "安全模式下无法联网测试"; return; }
        boolean free = mode == TranslationMode.FREE;
        if (free && !checkFree(true)) return;
        boolean anonymous = free && freeService == FreeService.MYMEMORY;
        var api = anonymous ? null : free ? freeService.api(freeKey) : draft();
        if (!anonymous && api == null) return;
        int version = revision;
        testing = true;
        testButton.active = false;
        status = "正在测试翻译…";
        var client = minecraft;
        CompletableFuture.supplyAsync(() -> free ? com.orqol.lang.FreeRoute.test(() -> anonymous ? MyMemory.test() : api.test()) : api.test()).whenComplete((s, ex) -> client.execute(() -> {
            testing = false;
            testButton.active = mode != TranslationMode.LOCAL;
            if (version == revision) status = ex == null ? s : "测试失败，请检查网络";
        }));
    }

    private void save() {
        var c = OrqolConfig.get();
        var api = new TranslationApi(url, model, key);
        boolean personal = mode == TranslationMode.PERSONAL;
        if (personal && (!api.key().isEmpty() || !TranslationApi.validUrl(api.endpoint()) || api.model().isEmpty())
                && draft() == null) return;
        if (mode == TranslationMode.FREE && !checkFree(false)) return;
        synchronized (c) {
            if (mode == TranslationMode.FREE) c.selectFreeService(freeService, freeKey);
            if (personal) {
                c.chatAiEndpoint = api.endpoint();
                c.chatAiModel = api.model();
                c.chatAiApiKey = api.key();
            }
            c.translationMode = mode == TranslationMode.FREE && freeService != FreeService.MYMEMORY && freeKey.isBlank()
                    ? TranslationMode.LOCAL : mode;
            c.save();
        }
        LinguaPort.refreshChatAiSettings();
        Lang.invalidateTranslationCaches();
        onClose();
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float tick) {
        super.extractRenderState(g, mx, my, tick);
        if (mode == TranslationMode.FREE) {
            boolean anonymous = freeService == FreeService.MYMEMORY;
            g.centeredText(font, MenuText.pick("优先 LF · 必应 → Google → 备选服务", "LF · Bing → Google → Fallback"), width/2, top+53, 0xFFA2D8FF);
            if (anonymous) {
                g.centeredText(font, MenuText.tr("未命中的聊天、私聊、界面和搜索词会发给第三方。"), width/2, top+71, 0xFFE4E8ED);
                g.centeredText(font, MenuText.pick("文本可能被长期保存。全部失败则保留原文。", "Text may be stored. Original shown if all fail."), width/2, top+88, 0xFFFFD68A);
            } else {
                g.centeredText(font, MenuText.pick("模型 · ", "Model · ") + freeService.model, width/2, top+69, 0xFFE4E8ED);
                g.centeredText(font, MenuText.pick("聊天、私聊等发给第三方，密钥仅供备选服务。", "Third parties receive text. Key for fallback only."), width/2, top+140, 0xFFBCC7CD);
                g.centeredText(font, MenuText.tr(freeService.hint), width/2, top+153, 0xFFBCC7CD);
            }
            if (!status.isEmpty()) g.centeredText(font, font.plainSubstrByWidth(MenuText.tr(status), span), width/2, actions-14,
                    status.startsWith("测试译文") || status.startsWith("翻译成功") ? 0xFF8DE5AE : 0xFFFFD68A);
            return;
        }
        if (mode == TranslationMode.LOCAL) {
            g.centeredText(font, MenuText.tr("仅使用本地词库和缓存"), width/2, top+33, 0xFFA2D8FF);
            g.centeredText(font, MenuText.tr("不发送翻译请求，未命中时显示原文。"), width/2, top+50, 0xFFE4E8ED);
            g.centeredText(font, MenuText.tr("已保存的密钥会保留。"), width/2, top+65, 0xFFBCC7CD);
            return;
        }
        if (advanced) {
            String label = provider == Provider.QWEN ? "接口地址 · 可换成百炼工作空间地址" : "接口地址 · Base URL 或完整地址";
            g.text(font, MenuText.tr(label), left, keyY-79, 0xFFC4D1DC);
            g.text(font, MenuText.tr(provider == Provider.ARK ? "模型 ID 或接入点 ID" : "模型 ID"), left, keyY-45, 0xFFC4D1DC);
        }
        g.text(font, "API Key", left, keyY-11, 0xFFC4D1DC);
        g.centeredText(font, MenuText.tr("密钥保存在本机，待译文本会发给服务商，可能计费。"), width/2, keyY+25, 0xFFBCC7CD);
        if (!status.isEmpty()) g.centeredText(font, MenuText.tr(status), width/2, keyY+39,
                status.startsWith("翻译成功") ? 0xFF8DE5AE : 0xFFFFD68A);
    }
}
