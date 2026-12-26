package com.orqol.lang;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.orqol.config.OrqolConfig;
import java.net.URI;
import java.util.*;

/** One immutable request snapshot for LF, search, outbound chat and the settings test. */
public record TranslationApi(String endpoint, String model, String key) {
    public enum Provider {
        DEEPSEEK("DeepSeek", "https://api.deepseek.com", "deepseek-flash"),
        QWEN("阿里云百炼", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
        ARK("火山方舟", "https://ark.cn-beijing.volces.com/api/v3", ""),
        GLM("智谱 AI", "https://open.bigmodel.cn/api/paas/v4", "glm-4.5-flash"),
        KIMI("Kimi", "https://api.moonshot.cn/v1", "kimi-k2.5"),
        SILICON("硅基流动", "https://api.siliconflow.cn/v1", "Qwen/Qwen3-8B"),
        BAIDU("百度千帆", "https://qianfan.baidubce.com/v2", "ernie-4.5-turbo-32k"),
        CUSTOM("自定义 · OpenAI 兼容", "", "");

        public final String title, base, model;
        Provider(String title, String base, String model) {
            this.title = title;
            this.base = base;
            this.model = model;
        }
        public static Provider of(String url) {
            String h = host(url);
            if (h.endsWith(".maas.aliyuncs.com")) return QWEN;
            for (Provider p : values()) if (p != CUSTOM && h.equals(host(p.base))) return p;
            return CUSTOM;
        }
    }

    private static final Gson JSON = new Gson();
    private static final String PATH = "/chat/completions";

    public TranslationApi {
        endpoint = normalize(endpoint);
        model = clean(model);
        key = clean(key);
    }

    @Override public String toString() { return "TranslationApi[" + host(endpoint) + "]"; }

    public static TranslationApi current() {
        var c = OrqolConfig.get();
        synchronized (c) {
            if (!c.translationEnabled() || c.selectedMode() == OrqolConfig.TranslationMode.LOCAL) return new TranslationApi("", "", "");
            if (c.selectedMode() == OrqolConfig.TranslationMode.FREE) {
                var service = c.freeService;
                return service == null || service == FreeService.MYMEMORY
                        ? new TranslationApi("", "", "") : service.api(c.freeKey(service));
            }
            return new TranslationApi(c.chatAiEndpoint, c.chatAiModel, c.chatAiApiKey);
        }
    }
    private static String clean(String s) { return s == null ? "" : s.strip(); }

    public static String normalize(String url) {
        String s = clean(url).replaceFirst("/+$", "");
        return s.isEmpty() || s.endsWith(PATH) ? s : s + PATH;
    }
    private static String host(String url) {
        try { return URI.create(clean(url)).getHost().toLowerCase(Locale.ROOT); }
        catch (RuntimeException e) { return ""; }
    }

    public static boolean sameOrigin(String a, String b) {
        try {
            URI x = URI.create(clean(a)), y = URI.create(clean(b));
            return !host(a).isEmpty() && host(a).equals(host(b))
                    && x.getScheme().equalsIgnoreCase(y.getScheme()) && x.getPort() == y.getPort();
        } catch (RuntimeException e) { return false; }
    }

    public static boolean validUrl(String url) {
        try {
            URI u = URI.create(clean(url));
            String h = host(url);
            boolean local = h.equals("localhost") || h.equals("127.0.0.1") || h.equals("[::1]");
            return !h.isEmpty() && (u.getPort() == -1 || u.getPort() > 0 && u.getPort() <= 65535)
                    && ("https".equalsIgnoreCase(u.getScheme()) || local && "http".equalsIgnoreCase(u.getScheme()))
                    && u.getUserInfo() == null && u.getQuery() == null && u.getFragment() == null
                    && !u.getPath().contains("/chat/completions/");
        } catch (RuntimeException e) { return false; }
    }

    public String problem() {
        if (!validUrl(endpoint)) return "请填写 HTTPS 接口地址，不含查询参数";
        if (model.isBlank()) return "请填写模型或接入点 ID";
        if (key.isEmpty()) return "请填写 API Key";
        if (!key.matches("[!-~]+")) return "请仅粘贴密钥，不含 Bearer 或空格";
        return "";
    }

    public String body(String system, String user, int tokens) {
        Map<String,Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        if (FreeService.match(this) == FreeService.GROQ) {
            payload.put("max_completion_tokens", tokens);
            payload.put("reasoning_effort", "none");
        } else payload.put("max_tokens", tokens);
        var messages = new ArrayList<Map<String,String>>();
        if (!system.isBlank()) messages.add(Map.of("role","system","content",system));
        messages.add(Map.of("role","user","content",user));
        payload.put("messages", messages);
        String m = model.toLowerCase(Locale.ROOT);
        Provider p = Provider.of(endpoint);
        boolean kimi = p == Provider.KIMI && m.startsWith("kimi-k2.5");
        if (kimi || (p == Provider.DEEPSEEK && (m.startsWith("deepseek-v4") || m.equals("deepseek-flash")))
                || (p == Provider.GLM && m.startsWith("glm-4.5"))
                || (p == Provider.ARK && m.startsWith("doubao-seed-1-6"))) {
            payload.put("thinking", Map.of("type","disabled"));
        }
        if ((p == Provider.QWEN && (m.equals("qwen-plus") || m.startsWith("qwen3-")))
                || (p == Provider.SILICON && m.equals("qwen/qwen3-8b"))) payload.put("enable_thinking", false);
        if (p != Provider.KIMI) payload.put("temperature", 0.2);
        return JSON.toJson(payload);
    }

    public String translate(String system, String user, int tokens, int timeout) throws Exception {
        if (!problem().isEmpty()) return null;
        var service = FreeService.match(this);
        if (service != null && service.coolingDown()) return null;
        var r = HttpTransport.postJson(endpoint, body(system, user, tokens), key, timeout);
        if (service != null) service.onResponse(r.status());
        return r.status() == 200 ? content(r.body()) : null;
    }

    static String content(String body) {
        try {
            var msg = JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("choices")
                    .get(0).getAsJsonObject().getAsJsonObject("message");
            var value = msg.get("content");
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return null;
            String text = value.getAsString().strip();
            if (text.startsWith("<think>")) {
                int end = text.indexOf("</think>");
                if (end < 0) return null;
                text = text.substring(end + 8).strip();
            }
            return text.isEmpty() ? null : text;
        } catch (RuntimeException e) { return null; }
    }

    public String test() {
        if (!problem().isEmpty()) return problem();
        long start = System.nanoTime();
        try {
            var r = HttpTransport.postJson(endpoint, body("只输出简体中文译文。", "Diamond sword", 128), key, 15);
            String err = diagnose(r);
            var service = FreeService.match(this);
            if (service != null && err.isEmpty()) service.reset();
            return err.isEmpty() ? "翻译成功 · " + (System.nanoTime() - start) / 1_000_000 + " ms" : err;
        } catch (Exception ex) { return "连接失败，请检查地址与网络"; }
    }

    static String diagnose(HttpTransport.Response r) {
        if (r.status() == 200) {
            String s = content(r.body());
            if (s != null) return s.contains("剑") && s.contains("钻") ? "" : "已连接，译文不符合预期";
        }
        String msg = r.body().toLowerCase(Locale.ROOT);
        if (r.status() == 402 || msg.contains("insufficient_balance") || msg.contains("insufficient balance")
                || msg.contains("余额不足")) return "账户余额不足";
        if (msg.contains("model_not_found") || msg.contains("invalidmodel") || msg.contains("model not found"))
            return "模型不存在或未开通";
        return switch (r.status()) {
            case 0 -> "连接失败，请检查网络";
            case 200 -> "未收到译文，请检查模型与协议";
            case 401 -> "API Key 无效";
            case 403 -> "无访问权限，请检查密钥和模型授权";
            case 404 -> "请检查接口地址和模型 ID";
            case 429 -> "请求受限，请检查频率和额度";
            case 400, 422 -> "请检查模型 ID 和接口参数";
            default -> "翻译失败 · HTTP " + r.status();
        };
    }
}
