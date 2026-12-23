package com.orqol.api;

import net.minecraft.world.phys.AABB;

/**
 * Duck interface for entities whose vanilla culling box is far too generous.
 *
 * <p>Origin Realms decorations are item-display entities scaled up to several blocks; their
 * server-set width/height is what vanilla culls with, while the visible model can be much smaller
 * (or offset). Storing the model-derived box here lets the culling pass use something tight.
 */
public interface OrqolCullBox {
	AABB orqol$cullingBox();

	void orqol$setCullingBox(AABB box);

	ModelBoxCache orqol$modelBoxCache();

	void orqol$setModelBoxCache(ModelBoxCache cache);
}
