package com.orqol.render;

import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;

import java.util.ArrayList;

/** Iris 替换 OR 的 item.fsh 后，用独立顶点色还原罐壁透明度。 */
public final class FurnitureGlass {
	private static final Identifier TUBE = Identifier.fromNamespaceAndPath("minecraft",
		"custom/furniture/space/cryotank_tube");
	private static final Identifier FLUID = Identifier.fromNamespaceAndPath("minecraft",
		"custom/furniture/halloween/organ_jar_fluid");
	// OR 将纹理 alpha 252 解码为 0.75。光影直接乘顶点色，252/255 × 194/255 ≈ 0.752。
	private static final int GLASS_ALPHA = Math.round(0.75f * 255 * 255 / 252);
	private record Cache(ItemQuads source, ItemQuads glass) {}
	private static final Cache[] CACHE = new Cache[3];

	private FurnitureGlass() {}

	public static void apply(Display.ItemDisplay entity, ItemStackRenderState state) {
		var display = entity.itemRenderState();
		if (display == null) return;
		var data = display.itemStack().get(DataComponents.CUSTOM_MODEL_DATA);
		int slot = data == null ? -1 : modelSlot(data.getFloat(0));
		if (slot < 0 || OrqolConfig.get().safeMode || !OrqolGate.isOriginRealms()) return;
		for (int i = 0; i < state.activeLayerCount; i++) {
			var layer = state.layers[i];
			if (layer.specialRenderer != null || layer.quads.all().isEmpty()
					|| (layer.tintLayers != null && layer.tintLayers.size() > 1)) continue;
			var source = layer.quads;
			// 同一模型的展示实体共用烘焙结果。资源重载后对象身份改变，自然失效。
			Cache current = CACHE[slot];
			if (current == null || current.source != source) {
				current = new Cache(source, remap(source, slot));
				CACHE[slot] = current;
			}
			if (current.glass == source) continue;
			// 罐壁和气泡共用 tint 0。保留气泡原色，纸模型没有 tint 时补白色。
			var colors = layer.tintLayers();
			if (colors.isEmpty()) colors.add(-1);
			colors.add(glassColor(colors.getInt(0)));
			layer.setQuads(current.glass);
		}
	}

	static int modelSlot(Float value) {
		if (value == null) return -1;
		return switch (value.intValue()) {
			case 15128 -> 0; // Cryotank
			case 3613 -> 1;  // Brain Jar
			case 3614 -> 2;  // Eye Jar
			default -> -1;
		};
	}

	static int glassColor(int tint) {
		return (Math.round((tint >>> 24) * GLASS_ALPHA / 255f) << 24) | (tint & 0xffffff);
	}

	static boolean matchesSprite(int slot, Identifier name) {
		return switch (slot) {
			case 0 -> TUBE.equals(name);
			case 1, 2 -> FLUID.equals(name);
			default -> false;
		};
	}

	static ItemQuads remap(ItemQuads source, int slot) {
		var all = source.all();
		ArrayList<BakedQuad> copy = null;
		for (int i = 0; i < all.size(); i++) {
			var q = all.get(i);
			var m = q.materialInfo();
			if (!matchesSprite(slot, m.sprite().contents().name())) continue;
			if (copy == null) copy = new ArrayList<>(all);
			var atlas = m.sprite().atlasLocation();
			var glass = new BakedQuad.MaterialInfo(m.sprite(), m.layer(),
				RenderTypes.itemTranslucent(atlas), RenderTypes.itemTranslucentGlint(atlas),
				RenderTypes.itemTranslucentGlintSpecial(atlas), 1, m.shadeDirectionOverride(), m.lightEmission());
			copy.set(i, new BakedQuad(q.position0(), q.position1(), q.position2(), q.position3(),
				q.packedUV0(), q.packedUV1(), q.packedUV2(), q.packedUV3(), q.direction(), glass));
		}
		return copy == null ? source : ItemQuads.split(copy);
	}
}
