package com.orqol.render.finish;

import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * View-space affine mapping of one finish quad.
 *
 * <p>The server item shader passes {@code viewPos = (ModelViewMat * vec4(Position, 1)).xyz} to
 * {@code finishGet}. finish 15/16 ({@code finishSoap} / {@code finishBubble}) derive their bubble
 * highlight direction from that per-fragment view position, so the highlight moves when the camera
 * (or the object) moves relative to the surface. The server's finish 8/11/12/14 also read the
 * per-quad normal (or the {@code ModelViewMat} view axis), which the old flat bake replaced with a
 * constant. This record carries both the view-position affine map ({@code o/u/v}) and the projected
 * quad normal ({@code n}) so every view-dependent finish can be re-baked for the current frame.
 *
 * <p>For one planar quad {@code viewPos} is affine in faceUV. The server item.vsh gives the quad
 * vertices faceUV (0,0), (0,1), (1,1), (1,0), so the mapping is
 * {@code origin = P0, u = P3 - P0, v = P1 - P0}. Values are quantised: the same geometry computed
 * every frame then produces an equal key and does not force a new bake just because of float noise.
 */
public record FinishView(float ox, float oy, float oz,
		float ux, float uy, float uz, float vx, float vy, float vz,
		float nx, float ny, float nz) implements FinishViewKey {
	private static final float POSITION_QUANT = 1024.0F;
	private static final float AXIS_QUANT = 4096.0F;
	private static final float NORMAL_QUANT = 4096.0F;

	static final class Scratch {
		final Vector3f p0 = new Vector3f();
		final Vector3f p1 = new Vector3f();
		final Vector3f p3 = new Vector3f();
		final Vector3f normal = new Vector3f();
		final Vector4f projected = new Vector4f();
	}

	/**
	 * Returns null when the quad cannot provide a finite view-space mapping or normal.
	 *
	 * <p>{@code normalAfterPose} is exactly what {@code VertexConsumer.putBakedQuad} uploads
	 * ({@code pose.transformNormal(quad.direction().getUnitVec3f())}). The server's item.vsh turns
	 * that into {@code ProjMat * ModelViewMat * vec4(Normal, 0)}; we take the same product here because
	 * the bake pass no longer has the actual item vertex shader's normal input.
	 */
	public static FinishView from(BakedQuad quad, Matrix4f viewMatrix,
			Matrix4f modelView, Matrix4f projection, org.joml.Vector3fc normalAfterPose) {
		return from(quad, viewMatrix, modelView, projection, normalAfterPose, new Scratch());
	}

	static FinishView from(BakedQuad quad, Matrix4f viewMatrix, Matrix4f modelView,
			Matrix4f projection, org.joml.Vector3fc normalAfterPose, Scratch scratch) {
		if (viewMatrix == null || modelView == null || projection == null || normalAfterPose == null) {
			return null;
		}
		Vector3f p0 = viewPoint(quad.position0(), viewMatrix, scratch.p0);
		Vector3f p1 = viewPoint(quad.position1(), viewMatrix, scratch.p1);
		Vector3f p3 = viewPoint(quad.position3(), viewMatrix, scratch.p3);
		if (p0 == null || p1 == null || p3 == null) {
			return null;
		}
		Vector3f normal = scratch.normal.set(normalAfterPose);
		if (!Float.isFinite(normal.x) || !Float.isFinite(normal.y) || !Float.isFinite(normal.z)
				|| normal.lengthSquared() < 1.0E-12F) {
			return null;
		}
		normal.normalize().mulDirection(modelView);
		Vector4f projected = scratch.projected.set(normal.x, normal.y, normal.z, 0.0F).mul(projection);
		if (!Float.isFinite(projected.x) || !Float.isFinite(projected.y)
				|| !Float.isFinite(projected.z) || projected.lengthSquared() < 1.0E-16F) {
			return null;
		}
		return new FinishView(
			quantise(p0.x, POSITION_QUANT), quantise(p0.y, POSITION_QUANT),
			quantise(p0.z, POSITION_QUANT),
			quantise(p3.x - p0.x, AXIS_QUANT), quantise(p3.y - p0.y, AXIS_QUANT),
			quantise(p3.z - p0.z, AXIS_QUANT),
			quantise(p1.x - p0.x, AXIS_QUANT), quantise(p1.y - p0.y, AXIS_QUANT),
			quantise(p1.z - p0.z, AXIS_QUANT),
			quantise(projected.x, NORMAL_QUANT), quantise(projected.y, NORMAL_QUANT),
			quantise(projected.z, NORMAL_QUANT));
	}

	private static Vector3f viewPoint(org.joml.Vector3fc position, Matrix4f viewMatrix, Vector3f target) {
		Vector3f point = target.set(position).mulPosition(viewMatrix);
		if (!Float.isFinite(point.x) || !Float.isFinite(point.y) || !Float.isFinite(point.z)) {
			return null;
		}
		return point;
	}

	private static float quantise(float value, float scale) {
		return Math.round(value * scale) / scale;
	}
}
