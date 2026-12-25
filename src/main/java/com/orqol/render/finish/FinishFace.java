package com.orqol.render.finish;

import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;

/**
 * 一个漆面面（quad）的 faceUV 映射与身份指纹：既用于 finish 16，也作为视角相关 finish 的逐面键。
 *
 * <p>服务端 item.vsh 按传入顶点顺序给出固定的 faceUV：
 * {@code (0,0), (0,1), (1,1), (1,0)}。finishBubble 根据 faceUV 的边界来裁气泡网格，所以这个映射
 * 必须每个面单独算，不能用整张贴图的 UV 近似。这里把该面在精灵内的 UV 矩形和从“面内局部 UV”
 * 到 faceUV 的仿射变换记录下来；烘焙时只把该面区域画成独立槽位，再按同样变换重写四角 UV。
 *
 * <p>映射数据全部量化到 1/4096，保证同一模型每帧算出的 key 完全一致（可复用槽位），同时精度远高于
 * 128px 精灵的一像素。
 *
 * <p>{@code quadKey} 是朝向 + 四个顶点局部坐标的指纹：UV 与 faceUV 完全相同的六个立方体面
 * 不能只靠映射区分（同一张 16x16 贴图、无 UV 旋转的 cube 六面 FinishFace 会完全相等），
 * 但每个面的 viewPos / viewDir 不同。指纹进 ContentKey 后每面有独立视角槽位，不再拿第一个面
 * 的视角给整块立方体用。
 */
public record FinishFace(float u0, float v0, float u1, float v1,
		float m00, float m01, float t0, float m10, float m11, float t1, long quadKey) {
	private static final float QUANT = 4096.0F;

	/** 顶点顺序见服务端 item.vsh 的 faceUV 数组。 */
	private static final float[][] FACE_UV = {{0.0F, 0.0F}, {0.0F, 1.0F}, {1.0F, 1.0F}, {1.0F, 0.0F}};

	public static FinishFace from(BakedQuad quad) {
		return from(quad, new Scratch());
	}

	// Owned by a single render plan. Only the immutable result enters the atlas cache.
	static final class Scratch {
		final float[] u = new float[4];
		final float[] v = new float[4];
	}

	static FinishFace from(BakedQuad quad, Scratch scratch) {
		TextureAtlasSprite sprite = quad.materialInfo().sprite();
		float spriteURange = sprite.getU1() - sprite.getU0();
		float spriteVRange = sprite.getV1() - sprite.getV0();
		if (spriteURange <= 1.0E-6F || spriteVRange <= 1.0E-6F) {
			return null;
		}
		float[] u = scratch.u;
		float[] v = scratch.v;
		float uMin = Float.POSITIVE_INFINITY;
		float uMax = Float.NEGATIVE_INFINITY;
		float vMin = Float.POSITIVE_INFINITY;
		float vMax = Float.NEGATIVE_INFINITY;
		for (int i = 0; i < 4; i++) {
			long packed = quad.packedUV(i);
			u[i] = quantize((UVPair.unpackU(packed) - sprite.getU0()) / spriteURange);
			v[i] = quantize((UVPair.unpackV(packed) - sprite.getV0()) / spriteVRange);
			uMin = Math.min(uMin, u[i]);
			uMax = Math.max(uMax, u[i]);
			vMin = Math.min(vMin, v[i]);
			vMax = Math.max(vMax, v[i]);
		}
		float uSpan = uMax - uMin;
		float vSpan = vMax - vMin;
		if (uSpan <= 1.0F / QUANT || vSpan <= 1.0F / QUANT) {
			return null;
		}
		float[] px = u;
		float[] py = v;
		for (int i = 0; i < 4; i++) {
			px[i] = (px[i] - uMin) / uSpan;
			py[i] = (py[i] - vMin) / vSpan;
		}

		// 求 faceUV = A * 面内UV + b。任意四边形上 faceUV 与 UV0 都是顶点属性线性插值，
		// 因而这个映射是仿射的；用前三个顶点解 A，再校验第四个顶点是否吻合。
		float ax = px[1] - px[0];
		float ay = py[1] - py[0];
		float bx = px[2] - px[0];
		float by = py[2] - py[0];
		float det = ax * by - ay * bx;
		if (Math.abs(det) < 1.0E-8F) {
			return null;
		}
		float q1u = FACE_UV[1][0] - FACE_UV[0][0];
		float q2u = FACE_UV[2][0] - FACE_UV[0][0];
		float q1v = FACE_UV[1][1] - FACE_UV[0][1];
		float q2v = FACE_UV[2][1] - FACE_UV[0][1];
		float m00 = (q1u * by - q2u * ay) / det;
		float m01 = (ax * q2u - bx * q1u) / det;
		float m10 = (q1v * by - q2v * ay) / det;
		float m11 = (ax * q2v - bx * q1v) / det;
		float t0 = FACE_UV[0][0] - (m00 * px[0] + m01 * py[0]);
		float t1 = FACE_UV[0][1] - (m10 * px[0] + m11 * py[0]);
		float p3u = m00 * px[3] + m01 * py[3] + t0;
		float p3v = m10 * px[3] + m11 * py[3] + t1;
		if (Math.abs(p3u - FACE_UV[3][0]) > 1.0E-2F || Math.abs(p3v - FACE_UV[3][1]) > 1.0E-2F) {
			return null;
		}

		return new FinishFace(uMin, vMin, uMax, vMax,
			quantize(m00), quantize(m01), quantize(t0),
			quantize(m10), quantize(m11), quantize(t1), quadKey(quad));
	}

	public float uSpan() {
		return u1 - u0;
	}

	public float vSpan() {
		return v1 - v0;
	}

	private static float quantize(float value) {
		return Math.round(value * QUANT) / QUANT;
	}

	private static long quadKey(BakedQuad quad) {
		long hash = 1469598103934665603L;
		hash = (hash ^ quad.direction().ordinal()) * 1099511628211L;
		for (int i = 0; i < 4; i++) {
			org.joml.Vector3fc position = quad.position(i);
			hash = (hash ^ Float.floatToIntBits(position.x())) * 1099511628211L;
			hash = (hash ^ Float.floatToIntBits(position.y())) * 1099511628211L;
			hash = (hash ^ Float.floatToIntBits(position.z())) * 1099511628211L;
		}
		return hash;
	}
}
