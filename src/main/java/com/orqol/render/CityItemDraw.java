package com.orqol.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.item.ItemDisplayContext;

/** Avoid the Iris Operation and its argument array only on a no-op rebind. */
public final class CityItemDraw {
	public interface Live {
		BufferBuilder orqol$activeBuilder(StagedVertexBuffer.Draw draw);
	}

	private CityItemDraw() {}

	// Iris 1.12.3 sets this flag for the duration of getVertexBuilder and restores
	// false. An existing draw creates no builder and writes no vertex in that call.
	// On unrecognised versions or state, keep the entire wrapper.
	private static final class Iris {
		static final ThreadLocal<?> FLAG = resolve();

		private static ThreadLocal<?> resolve() {
			try {
				var mod = FabricLoader.getInstance().getModContainer("iris");
				if (mod.isEmpty() || !"1.12.3+mc26.3".equals(mod.get().getMetadata()
						.getVersion().getFriendlyString())) return null;
				Class<?> type = Class.forName("net.irisshaders.iris.vertices.ImmediateState");
				return type.getField("skipExtension").get(null) instanceof ThreadLocal<?> flag ? flag : null;
			} catch (ReflectiveOperationException | LinkageError | SecurityException ignored) {
				return null;
			}
		}
	}

	private static Thread itemThread;
	private static boolean enabled;
	static long checks, hits;

	static void frame(boolean allow) {
		itemThread = null;
		enabled = allow && IrisProbe.shadersInUse() && Iris.FLAG != null;
	}

	public static void begin(ItemFeatureRenderer.Submit submit) {
		if (enabled && CityDisplayCache.activeFrame() != 0) {
			var context = submit.displayContext();
			itemThread = context != ItemDisplayContext.GUI && !context.firstPerson()
				&& submit.foilType() == ItemStackRenderState.FoilType.NONE ? Thread.currentThread() : null;
		}
	}

	public static void end() {
		if (Thread.currentThread() == itemThread) itemThread = null;
	}

	public static VertexConsumer builder(StagedVertexBuffer buffer, StagedVertexBuffer.Draw draw) {
		if (Thread.currentThread() == itemThread && buffer.getClass() == StagedVertexBuffer.class
				&& buffer instanceof Live live) {
			checks++;
			BufferBuilder current = live.orqol$activeBuilder(draw);
			if (current != null && Iris.FLAG.get() == Boolean.FALSE) {
				hits++;
				return current;
			}
		}
		return buffer.getVertexBuilder(draw);
	}
}
