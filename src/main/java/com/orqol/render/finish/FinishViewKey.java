package com.orqol.render.finish;

import org.joml.Matrix4fc;

/** 同一贴图、同一面在当前服包中影响烘焙结果的视角参数。 */
sealed interface FinishViewKey permits FinishView, FinishViewKey.Orientation {
	/** 只保存不可变的数值，不持有渲染线程的矩阵栈。 */
	record Orientation(float nx, float ny, float nz, float axisX, float axisY, float axisZ)
			implements FinishViewKey {}

	static FinishViewKey of(int finishId, FinishView view, Matrix4fc modelView) {
		return switch (finishId) {
			// 铬质和虹彩还会反射 ModelViewMat * vec4(0, 0, -1, 0)，平移不参与。
			case 8, 12 -> new Orientation(view.nx(), view.ny(), view.nz(),
				-modelView.m20(), -modelView.m21(), -modelView.m22());
			// 宝箱的亮度和雪花的偏移只使用投影后的法线。
			case 11, 14 -> new Orientation(view.nx(), view.ny(), view.nz(), 0, 0, 0);
			// 肥皂泡和气泡的描边、高光取决于逐像素位置。未知漆面也保留完整几何。
			default -> view;
		};
	}
}
