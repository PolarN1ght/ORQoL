package com.orqol.render.finish;

import java.lang.reflect.Method;

import net.fabricmc.loader.api.FabricLoader;

/**
 * 判断「外部着色器管线」（Iris 光影）是否正在接管渲染，以及当前是否阴影 pass。
 *
 * <p>漆面在资源包里是由核心着色器 `item.vsh/fsh` 画的；Iris 会把这些核心着色器整个替换掉，
 * 于是漆面控制色被当普通 tint 相乘，物品整片洋红。这个类就是「现在是不是这种情形」的判定。
 *
 * <p><b>性能（5.9.6）</b>：这两个判定在提交接缝上每秒被调用十万次。旧写法每次调用都做
 * {@code Class.forName} + 两次 {@code getMethod} + {@code invoke}（外加 isModLoaded 的 map 查询），
 * 实测约 0.65 µs/次，主城 52 万次/5s 就是 350 ms 上下。现在**只解析一次**，把 Method 与 Iris
 * API 实例缓存下来，稳态只剩一次 {@code invoke}。
 *
 * <p>降级语义保持不变：Iris 存在但 API 调不到时，{@link #isActive()} 仍按「光影开着」处理
 * （宁可走兼容路径，也不要露出洋红），{@link #isShadowPass()} 仍返回 false。
 */
public final class ExternalShaderPipeline {
	private static final String IRIS_API = "net.irisshaders.iris.api.v0.IrisApi";
	/** 共享空参数数组，避免每次反射调用都新建 varargs 数组（主城性能模式的阴影检查每帧调用很多次）。 */
	private static final Object[] EMPTY_ARGS = new Object[0];

	/** 解析状态：一次解析后不再重复反射查类。 */
	private static volatile boolean resolved;
	private static boolean irisPresent;
	private static Object apiInstance;
	private static Method isShaderPackInUse;
	private static Method isRenderingShadowPass;

	private static final com.orqol.util.RetryGuard<Method> errors = new com.orqol.util.RetryGuard<>(2);

	public static synchronized void reset() {
		isShaderPackInUse = isRenderingShadowPass = null;
		apiInstance = null;
		irisPresent = false;
		errors.clear();
		resolved = false;
	}

	private ExternalShaderPipeline() {
	}

	/** 懒解析（线程安全）：只有第一次会走反射查类，之后都是字段读。 */
	private static void resolve() {
		if (resolved) {
			return;
		}
		synchronized (ExternalShaderPipeline.class) {
			if (resolved) {
				return;
			}
			try {
				irisPresent = FabricLoader.getInstance().isModLoaded("iris");
				if (irisPresent) {
					Class<?> apiClass = Class.forName(IRIS_API);
					apiInstance = apiClass.getMethod("getInstance").invoke(null);
					isShaderPackInUse = apiClass.getMethod("isShaderPackInUse");
					isRenderingShadowPass = apiClass.getMethod("isRenderingShadowPass");
				}
			} catch (Throwable ignored) {
				// 解析失败保持 null，下面按各自的降级语义处理。
			}
			resolved = true;
		}
	}

	public static boolean isActive() {
		return activeOr(true);
	}

	// The statue correction and finish fallback deliberately use different defaults.
	public static boolean activeOr(boolean fallback) {
		resolve();
		return irisPresent && query(isShaderPackInUse, fallback);
	}

	public static boolean isShadowPass() {
		resolve();
		// Shadow and main passes can alternate within a single frame.
		return irisPresent && query(isRenderingShadowPass, false);
	}

	private static boolean query(Method method, boolean fallback) {
		if (method == null || apiInstance == null || (!errors.empty() && errors.blocked(method))) return fallback;
		try {
			Object value = method.invoke(apiInstance, EMPTY_ARGS);
			if (value instanceof Boolean flag) {
				errors.success(method);
				return flag;
			}
		} catch (Throwable ignored) {
			// Optional integration. Never let a broken API interfere with the other query.
		}
		errors.fail(method);
		return fallback;
	}
}
