package com.orqol.lang;

import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * AI 请求的传输层。
 *
 * <p>正常情况下用 Java 的 {@link HttpClient}（HTTP/1.1、明确不走代理）；
 * 但当本机网络栈对 Java 进程有拦截（表现为 TCP 能连、TLS 读超时）时，
 * 自动退回系统自带的 {@code curl.exe}——curl 走的是另一条网络路径，实测可用。
 */
public final class HttpTransport {
	private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("ORQoL/Net");

	private static volatile HttpClient clientRef;
	/** 本机会话里 Java 通道一旦失败就永久改用 curl，避免每次都先等 10 秒超时。 */
	private static volatile boolean curlOnly;

	private HttpTransport() {
	}

	public record Response(int status, String body) {
	}

	private static HttpClient client() {
		HttpClient c = clientRef;
		if (c == null) {
			synchronized (HttpTransport.class) {
				c = clientRef;
				if (c == null) {
					c = HttpClient.newBuilder()
						.version(HttpClient.Version.HTTP_1_1)
						.followRedirects(HttpClient.Redirect.NEVER)
						.proxy(NoProxy.INSTANCE)
						.connectTimeout(Duration.ofSeconds(2))
						.build();
					clientRef = c;
				}
			}
		}
		return c;
	}

	/** POST JSON：先试 Java 客户端，失败再退回 curl.exe。 */
	public static Response postJson(String url, String json, String bearer, int timeoutSeconds) throws Exception {
		if (bearer == null || bearer.isBlank() || !TranslationApi.validUrl(url))
			throw new IllegalArgumentException("Missing credentials or invalid translation endpoint");
		if (curlOnly) {
			return curlPost(url, json, bearer, timeoutSeconds);
		}
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(timeoutSeconds))
				.header("Content-Type", "application/json")
				.header("Authorization", "Bearer " + bearer)
				.POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
				.build();
			HttpResponse<String> response =
				client().send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			return new Response(response.statusCode(), response.body());
		} catch (java.net.ConnectException | java.net.http.HttpConnectTimeoutException e) {
			curlOnly = true;
			LOG.warn("[网络] Java 客户端失败（{}），本会话后续一律改用 curl.exe", e.toString());
			return curlPost(url, json, bearer, timeoutSeconds);
		}
	}

	private static Response curlPost(String url, String json, String bearer, int timeoutSeconds) throws Exception {
		ProcessBuilder pb = new ProcessBuilder(List.of(
			"curl.exe", "-q", "--globoff", "-s", "-m", String.valueOf(timeoutSeconds),
			"-o", "-", "-w", "\n__STATUS__:%{http_code}",
			"-X", "POST", url,
			"-H", "Content-Type: application/json",
			"--config", "-"));
		pb.redirectErrorStream(true);
		Process process = pb.start();
		try (OutputStream in = process.getOutputStream()) {
			// Neither the key nor the text should appear in the process command line.
			String config = "header = \"Authorization: Bearer " + quote(bearer)
					+ "\"\ndata-binary = \"" + quote(json) + "\"\n";
			in.write(config.getBytes(StandardCharsets.UTF_8));
		}
		String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		process.waitFor();
		int status = 0;
		int mark = out.lastIndexOf("__STATUS__:");
		String body = out;
		if (mark >= 0) {
			body = out.substring(0, mark);
			String tail = out.substring(mark + "__STATUS__:".length()).trim();
			try {
				status = Integer.parseInt(tail.split("\\s+")[0]);
			} catch (NumberFormatException ignored) {
			}
		}
		LOG.info("[网络] curl 返回 status={} bodyLen={}", status, body.length());
		return new Response(status, body.strip());
	}

	private static String quote(String input) {
		return input.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
	}

	private static final class NoProxy extends java.net.ProxySelector {
		static final NoProxy INSTANCE = new NoProxy();

		@Override
		public List<java.net.Proxy> select(URI uri) {
			return List.of(java.net.Proxy.NO_PROXY);
		}

		@Override
		public void connectFailed(URI uri, java.net.SocketAddress sa, java.io.IOException ioe) {
		}
	}
}
