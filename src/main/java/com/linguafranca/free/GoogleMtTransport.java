package com.linguafranca.free;

import java.util.List;

/**
 * Google Clients5 / GTX 免费翻译通道抽象接口：生产环境由 {@link GoogleMtClient} 实现，
 * 离线测试可注入确定性 Mock/Replay 实现以端到端验证降级、乱码拦截与锚点自愈。
 */
public interface GoogleMtTransport {
    boolean isClients5Available();

    void markClients5Cooldown();

    boolean isGtxAvailable();

    void markGtxCooldown();

    void resetCooldowns();

    List<GoogleMtClient.Clients5Item> requestClients5Batch(List<String> chunk, String from, String to, boolean htmlFormat);

    String requestGtxSingle(String text, String from, String to);

}
