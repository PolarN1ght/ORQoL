package com.linguafranca.core;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 热路径去重诊断日志工具：避免渲染循环每秒刷屏，同时彻底消除“静默吞异常”导致的排查盲区。
 */
public final class LogOnce {
    private static final Logger LOG = LoggerFactory.getLogger("lingua-franca");
    private static final int MAX_KEYS = 256;
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private LogOnce() {
    }

    /** 同一 key 整个会话仅打一次 WARN（带异常信息与简明栈），后续调用零开销静默返回。 */
    public static void warn(String key, String message, Throwable cause) {
        if (key == null || LOGGED.contains(key)) {
            return;
        }
        if (LOGGED.size() >= MAX_KEYS) {
            return;
        }
        if (LOGGED.add(key)) {
            if (cause == null) {
                LOG.warn("[lingua] {} (key={})", message, key);
            } else {
                LOG.warn("[lingua] {} (key={}): {}", message, key, cause.toString(), cause);
            }
        }
    }

    public static void warn(String key, String message) {
        warn(key, message, null);
    }

    /** 仅供单元测试重置去重表。 */
    public static void resetForTests() {
        LOGGED.clear();
    }
}
