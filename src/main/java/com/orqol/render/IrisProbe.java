package com.orqol.render;

import com.orqol.render.finish.ExternalShaderPipeline;

/**
 * 光影是否正在使用（Iris 着色器包生效中）。
 *
 * <p>为什么需要它：服务端资源包把雕像的六个部件编码成 {@code item_display} 的
 * {@code transformation.translation.y}（−8192−256×slot），再由资源包自己的 {@code entity}
 * 核心着色器把顶点搬回原位。Iris 换上光影包的核心着色器后这段补偿不再执行，部件留在
 * 8000 多格以下，雕像就整体消失。所以「光影下自己补一次位移」这件事必须先判断光影状态。
 *
 * <p>性能约束（见交接须知第 16 节）：反射不能进渲染热路径。这里每个客户端 tick 更新一次
 * 缓存值，取用时只有一次静态读取；未安装 Iris 时第一次解析失败后永久返回 false，不抛异常。
 */
public final class IrisProbe {
	private static volatile boolean inUse;

	private IrisProbe() {
	}

	/** 当前是否有光影包生效。热路径只读这个字段。 */
	public static boolean shadersInUse() {
		return inUse;
	}

	/** 每个客户端 tick 调一次，刷新缓存。 */
	public static void tick() {
		inUse = ExternalShaderPipeline.activeOr(false);
	}

	public static void reset() {
		inUse = false;
	}
}
