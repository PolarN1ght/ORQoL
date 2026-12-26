package com.orqol.lang;

/** Fixed destinations. A saved credential is never used with another service or a custom host. */
public enum FreeService {
    MYMEMORY("MyMemory", "", "", "https://mymemory.translated.net/terms-and-conditions",
            "免注册 · 每天最多 5000 字符"),
    SILICON("硅基流动", "https://api.siliconflow.cn/v1", "Qwen/Qwen3-8B",
            "https://cloud.siliconflow.cn/account/ak", "需实名认证 · 请确认该模型仍为免费"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "openrouter/free",
            "https://openrouter.ai/settings/keys", "注册后创建密钥 · 由平台分配免费模型"),
    GROQ("Groq", "https://api.groq.com/openai/v1", "qwen/qwen3.8-27b",
            "https://console.groq.com/keys", "仅限 Free 套餐 · 付费账户可能扣费");

    public final String title, base, model, link, hint;
    private volatile long retryAt;

    FreeService(String title, String base, String model, String link, String hint) {
        this.title = title;
        this.base = base;
        this.model = model;
        this.link = link;
        this.hint = hint;
    }

    public TranslationApi api(String key) {
        if (this == MYMEMORY) throw new IllegalStateException("MyMemory uses anonymous GET");
        return new TranslationApi(base, model, key);
    }

    public boolean coolingDown() { return System.currentTimeMillis() < retryAt; }
    public void reset() { retryAt = 0; }
    void onResponse(int status) {
        if (status == 429 || status == 402 || status == 401 || status == 403) {
            retryAt = System.currentTimeMillis() + 60_000L;
        }
    }

    static FreeService match(TranslationApi api) {
        for (var item : values()) {
            if (item != MYMEMORY && item.model.equals(api.model())
                    && (item.base + "/chat/completions").equals(api.endpoint())) return item;
        }
        return null;
    }
}
