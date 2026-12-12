package com.orqol;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

/**
 * 最早执行的入口：在任何 HTTP 客户端创建之前把 JVM 网络栈强制到 IPv4。
 *
 * <p>部分网络环境下 DNS 只返回 IPv6 地址、而 IPv6 实际不可达，Java 默认优先 IPv6，
 * 于是所有 AI 请求都表现为 {@code HttpConnectTimeoutException: HTTP connect timed out}。
 */
public final class OrqolPreLaunch implements PreLaunchEntrypoint {
	@Override
	public void onPreLaunch() {
		try {
			System.setProperty("java.net.preferIPv4Stack", "true");
			System.setProperty("java.net.preferIPv6Addresses", "false");
			org.slf4j.LoggerFactory.getLogger("ORQoL/Net")
				.info("[网络] 已强制 IPv4（preferIPv4Stack=true）");
		} catch (Throwable ignored) {
		}
	}
}