package com.linguafranca;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linguafranca.core.Backend;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** DeepSeek / 任意 OpenAI 兼容接口。 */
public final class DeepSeekBackend implements Backend {
    private static final String SYSTEM = String.join("\n",
            "你是 Minecraft 游戏文本翻译器。把用户给出的英文翻译成简体中文。",
            "规则：",
            "1. 只输出译文，不要解释、不要引号、不要加原文；",
            "2. 保留数字、百分号、颜色代码（§a 之类）、占位符（%s、{0}、{{0}}）原样，绝不要删除或改动 {{0}}；",
            "3. 游戏术语用大陆玩家通用译名（例如 Enchant 附魔、Crate 宝箱/补给箱、Aether 天境、Rank 等级；饰品/商店语境中 Finish/Finishes 译为炫彩、Finish Chance 译为炫彩几率）；",
            "4. 名词短语保持简洁，适合直接显示在物品提示框里；",
            "5. 玩家名、公会名、服务器专有名词、会员等级名（VIP/PRO/MVP/ELITE/ULTRA/MYTHIC 保留大写英文，勿译成精英/神话/超级/专业）、网址/域名、@提及以及 / 开头的游戏命令及子命令（如 /realm invite、/ah、/msg）保持英文原文，不要意译（命令后的 [name]/[price] 参数说明可译为 [名称]/[价格]）。");

    private final LinguaConfig config;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .proxy(new java.net.ProxySelector() {
                @Override
                public java.util.List<java.net.Proxy> select(java.net.URI uri) {
                    return java.util.List.of(java.net.Proxy.NO_PROXY);
                }

                @Override
                public void connectFailed(java.net.URI uri, java.net.SocketAddress sa, java.io.IOException ioe) {
                }
            })
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public DeepSeekBackend(LinguaConfig config) {
        this.config = config;
    }

    @Override
    public String id() {
        return "deepseek";
    }

    @Override
    public String translate(String english) throws Exception {
        if (config.apiKey == null || config.apiKey.isBlank()) {
            return null;
        }
        String body = buildBody(english);
        com.orqol.lang.HttpTransport.Response res = com.orqol.lang.HttpTransport.postJson(
                trimSlash(config.baseUrl) + "/chat/completions", body, config.apiKey.trim(), 30);
        if (res.status() != 200) {
            String err = res.body();
            LinguaFrancaTranslate.LOG.warn("[lingua] deepseek HTTP {}: {}", res.status(),
                    err.length() > 200 ? err.substring(0, 200) : err);
            return null;
        }
        JsonObject json = JsonParser.parseString(res.body()).getAsJsonObject();
        if (!json.has("choices") || json.getAsJsonArray("choices").isEmpty()) {
            return null;
        }
        JsonObject message = json.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message");
        if (message == null || !message.has("content")) {
            return null;
        }
        String text = message.get("content").getAsString().trim();
        if (text.isEmpty() || text.equalsIgnoreCase(english)) {
            return null;
        }
        return text;
    }

    @Override
    public java.util.Map<String, String> translateBatch(java.util.List<String> texts) throws Exception {
        if (texts == null || texts.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < texts.size(); i += 20) {
            java.util.List<String> chunk = texts.subList(i, Math.min(texts.size(), i + 20));
            java.util.List<String> part = requestBatch(chunk);
            if (part == null || part.size() != chunk.size()) {
                return null;
            }
            out.addAll(part);
        }
        java.util.Map<String, String> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i < texts.size(); i++) {
            map.put(texts.get(i), out.get(i));
        }
        return map;
    }


    /** deepseek-flash 默认是思考模型，翻译场景下关闭 reasoning，否则短文本会耗尽 token 返回空。 */
    private java.util.Map<String, Object> basePayload(int maxTokens,
                                                      java.util.List<java.util.Map<String, String>> messages) {
        java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("model", config.model);
        payload.put("temperature", 0);
        payload.put("max_tokens", maxTokens);
        if (disableThinking()) {
            payload.put("thinking", java.util.Map.of("type", "disabled"));
        }
        payload.put("messages", messages);
        return payload;
    }

    private boolean disableThinking() {
        String model = config.model == null ? "" : config.model.toLowerCase(java.util.Locale.ROOT);
        String base = config.baseUrl == null ? "" : config.baseUrl.toLowerCase(java.util.Locale.ROOT);
        return base.contains("deepseek.com")
                && (model.contains("flash") || model.contains("reason") || model.startsWith("deepseek-v4"));
    }

    @Override
    public String translateToEnglish(String chinese) throws Exception {
        if (config.apiKey == null || config.apiKey.isBlank()) {
            return null;
        }
        String system = String.join("\n",
                "把玩家输入的中文翻译成西方玩家日常网络聊天用的英文（Minecraft / Discord 聊天口吻）。",
                "硬性风格要求：",
                "1) 首字母小写（玩家名、专有名词、缩写如 MVP、ID、GG 除外）；",
                "2) 句末不加句号；不加 em dash；不加感叹号；不额外添加原文没有的表情；",
                "2b) 语气平和友好，不要喊叫、不要命令式、不要攻击性或挑衅措辞；",
                "3) 不要修饰语、不要客套话、不要书面语，能省则省，句子尽量短；",
                "4) 可以用常见口语与缩写（idk, pls, thx, brb, gonna, wanna, ig, rn），但不要堆砌；",
                "5) 只输出英文，不要解释、不要引号；保留玩家名、数字、§ 颜色代码和 / 开头的命令。");
        java.util.Map<String, Object> payload = basePayload(200, java.util.List.of(
                java.util.Map.of("role", "system", "content", system),
                java.util.Map.of("role", "user", "content", chinese)));
        String body = new com.google.gson.Gson().toJson(payload);
        com.orqol.lang.HttpTransport.Response res = com.orqol.lang.HttpTransport.postJson(
                trimSlash(config.baseUrl) + "/chat/completions", body, config.apiKey.trim(), 20);
        if (res.status() != 200) {
            String err = res.body();
            LinguaFrancaTranslate.LOG.warn("[lingua] outbound HTTP {}: {}", res.status(),
                    err.length() > 160 ? err.substring(0, 160) : err);
            return null;
        }
        JsonObject json = JsonParser.parseString(res.body()).getAsJsonObject();
        if (!json.has("choices") || json.getAsJsonArray("choices").isEmpty()) {
            return null;
        }
        JsonObject message = json.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message");
        if (message == null || !message.has("content")) {
            return null;
        }
        String text = message.get("content").getAsString().trim();
        return text.isEmpty() ? null : casualize(text);
    }

    /**
     * 出站口语化后处理：去掉句末句号、首字母小写。
     *
     * <p>为什么在代码里兜一层：即使提示词已经要求“口语、小写、不加句号”，模型仍会偶尔给
     * "Hello there." 这种书面句。这里做确定性收尾，保证每条出站消息都像玩家随手打字：
     * <ul>
     *   <li>去掉结尾的 {@code . 。 ! ！}（保留原句中的问号）；</li>
     *   <li>首字母小写——除非首个词是全大写缩写（MVP/ID/GG）或整句以 {@code /} 命令开头；</li>
     *   <li>去掉首尾多余空白。</li>
     * </ul>
     */
    private static String casualize(String text) {
        String value = text.trim();
        if (value.isEmpty() || value.startsWith("/")) {
            return value;
        }
        // 去句末句号与感叹号（问号保留），再把句中多余的感叹号去掉：语气要平和。
        value = value.replaceAll("[.。!！]+$", "").replace("!", "").trim();
        if (value.isEmpty()) {
            return value;
        }
        char first = value.charAt(0);
        if (Character.isUpperCase(first)) {
            int end = 0;
            while (end < value.length() && (Character.isLetterOrDigit(value.charAt(end)) || value.charAt(end) == '\'')) {
                end++;
            }
            String head = value.substring(0, end);
            boolean acronym = head.length() > 1 && head.equals(head.toUpperCase(java.util.Locale.ROOT));
            if (!acronym) {
                value = Character.toLowerCase(first) + value.substring(1);
            }
        }
        return value.trim();
    }
    private java.util.List<String> requestBatch(java.util.List<String> chunk) throws Exception {
        String user = new com.google.gson.Gson().toJson(chunk);
        String system = String.join("\n",
                "你是一个 Minecraft 游戏文本翻译 API。",
                "输入是一个 JSON 字符串数组，请把每个元素翻译成简体中文。",
                "输出必须是同样长度、同样顺序的 JSON 字符串数组，不要输出任何解释或 Markdown 代码块。",
                "保留数字、颜色代码（§a）、占位符（%s、{0}、{{0}}）、玩家名、会员等级名（VIP/PRO/MVP/ELITE/ULTRA/MYTHIC 保留大写英文，勿译成精英/神话/超级/专业）、网址/域名与 / 开头的游戏命令及子命令（如 /realm invite、/ah、/msg）原样，绝不要改动或删除 {{0}}。命令后的 [name]/[price] 参数提示可译为 [名称]/[价格]。游戏术语用大陆通用译名（Aether→天境、Rank→等级，饰品/商店语境 Finish/Finishes→炫彩、Finish Chance→炫彩几率）。");
        java.util.Map<String, Object> payload = basePayload(2400, java.util.List.of(
                java.util.Map.of("role", "system", "content", system),
                java.util.Map.of("role", "user", "content", user)));
        String body = new com.google.gson.Gson().toJson(payload);
        com.orqol.lang.HttpTransport.Response res = com.orqol.lang.HttpTransport.postJson(
                trimSlash(config.baseUrl) + "/chat/completions", body, config.apiKey.trim(), 40);
        if (res.status() != 200) {
            String err = res.body();
            LinguaFrancaTranslate.LOG.warn("[lingua] deepseek HTTP {}: {}", res.status(),
                    err.length() > 200 ? err.substring(0, 200) : err);
            return null;
        }
        JsonObject json = JsonParser.parseString(res.body()).getAsJsonObject();
        if (!json.has("choices") || json.getAsJsonArray("choices").isEmpty()) {
            return null;
        }
        String content = json.getAsJsonArray("choices").get(0).getAsJsonObject()
                .getAsJsonObject("message").get("content").getAsString().trim();
        int start = content.indexOf('[');
        int end = content.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return null;
        }
        com.google.gson.JsonArray arr = JsonParser.parseString(content.substring(start, end + 1)).getAsJsonArray();
        java.util.List<String> out = new java.util.ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            out.add(arr.get(i).getAsString());
        }
        return out;
    }

    private String buildBody(String english) {
        Map<String, Object> payload = basePayload(800, List.of(
                        Map.of("role", "system", "content", SYSTEM),
                        Map.of("role", "user", "content", english)));
        return new com.google.gson.Gson().toJson(payload);
    }

    private static String trimSlash(String s) {
        String out = s.trim();
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }
}
