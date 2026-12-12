package com.orqol;

import java.io.InputStream;
import java.util.Properties;

/**
 * Whether this jar is the build meant for other people.
 *
 * <p>The mod carries a few commands that only exist to diagnose the translation and the drawing
 * seams: they print component trees, switch the UI dump on and print every drawn line into the log.
 * Those are useful while the interface is being matched to the server, and confusing - or a way to
 * fill the log with megabytes - for somebody who just wants to play. So the release jar is built
 * with {@code release=true} and does not register them at all; tab completion does not know them
 * either, which is the point.
 *
 * <p>The flag lives in a resource rather than in a constant so that one source tree can produce both
 * jars: {@code gradle releaseJar} rewrites this one file.
 */
public final class BuildInfo {
	private static final String RESOURCE = "/orqol-build.properties";

	private static Boolean release;

	private BuildInfo() {
	}

	public static boolean release() {
		// The system property exists so the self-tests can prove both builds behave differently
		// without rebuilding anything.
		String property = System.getProperty("orqol.release");
		if (property != null) {
			return Boolean.parseBoolean(property.trim());
		}
		Boolean cached = release;
		if (cached == null) {
			boolean value = false;
			try (InputStream in = BuildInfo.class.getResourceAsStream(RESOURCE)) {
				if (in != null) {
					Properties properties = new Properties();
					properties.load(in);
					value = Boolean.parseBoolean(properties.getProperty("release", "false").trim());
				}
			} catch (Exception ignored) {
				// A missing or unreadable flag means a development build, which is the safe default.
			}
			release = value;
			cached = value;
		}
		return cached;
	}
}
