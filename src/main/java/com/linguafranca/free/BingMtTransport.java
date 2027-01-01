package com.linguafranca.free;

import java.util.List;

/**
 * 必应免费翻译通道抽象接口：生产环境由 {@link BingWebClient} 实现，
 * 离线测试可注入确定性 Mock/Replay 实现以无网验证完整编排与兜底逻辑。
 */
public interface BingMtTransport {
    boolean isAvailable();

    void resetCooldown();

    void warmUpAsync();

    List<String> tryBatch(List<String> lines, String fromLang, String toLang);

    String trySingle(String text, String fromLang, String toLang, boolean htmlMode);
}
