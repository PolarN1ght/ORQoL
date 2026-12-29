package com.orqol.compat.projection;

import com.orqol.OrQol;
import com.orqol.compat.jade.ProjectionMaterials;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Collection;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;

/** Loaded by the BuildPrint mixins only. The host owns saving, presets and reset. */
public final class BuildPrintOptions {
	private BuildPrintOptions() {}
	public interface Values {
		boolean orqol$blocks();
		boolean orqol$coral();
		boolean orqol$axe();
		void orqol$blocks(boolean value);
		void orqol$coral(boolean value);
	}
	private static final MethodHandle GET = configGetter();
	private static boolean warned;
	private static MethodHandle configGetter() {
		try {
			// Read the current instance even after a native config reload.
			return MethodHandles.publicLookup().unreflect(Class.forName("com.buildprint.config.ConfigManager").getMethod("get"))
				.asType(MethodType.methodType(Values.class));
		} catch (ReflectiveOperationException | LinkageError e) {
			OrQol.LOGGER.warn("[ORQoL] BuildPrint config not available",e);
			return null;
		}
	}
	private static Values config() {
		if (GET==null || warned) return null;
		try { return (Values)GET.invokeExact(); }
		catch (Throwable t) {
			if (t instanceof Error error && !(error instanceof LinkageError)) throw error;
			warned=true;
			OrQol.LOGGER.warn("[ORQoL] Keeping native BuildPrint behavior",t);
			return null;
		}
	}
	public static boolean blocks() { var c=config();return c!=null && c.orqol$blocks(); }
	public static boolean coral() { var c=config();return c!=null && c.orqol$coral(); }
	public static boolean axe() { var c=config();return c!=null && c.orqol$blocks() && c.orqol$axe(); }
	public static boolean mapped(BlockState state) { return ProjectionMaterials.mapped(state) && blocks(); }
	public static String material(Object value) {
		String id=((ProjectionMaterials.Ref)value).id();
		return ("minecraft:note_block".equals(id) || id.endsWith("_leaves")) && blocks() ? ProjectionMaterials.material(value) : id;
	}
	public static void add(Object tab,Values cfg) {
		try {
			var toggle=tab.getClass().getMethod("toggle",Component.class,Component.class,boolean.class,BooleanSupplier.class,Consumer.class);
			for (String key:new String[]{"blocks","coral"}) {
				boolean blocks=key.equals("blocks");
				BooleanSupplier read=blocks ? cfg::orqol$blocks : cfg::orqol$coral;
				Consumer<Boolean> write=blocks ? cfg::orqol$blocks : cfg::orqol$coral;
				String label="orqol.buildprint."+key;
				toggle.invoke(tab,Component.translatable(label),Component.translatable(label+".tip"),true,read,write);
			}
		} catch (ReflectiveOperationException | LinkageError e) {
			OrQol.LOGGER.warn("[ORQoL] Could not add BuildPrint settings",e);
		}
	}
	// A diff stores required counts using the material IDs in effect at creation.
	// Use the host's rebuild path to retain cell verdicts and invalidate sliced totals.
	public static void refresh() {
		try {
			var active=(Collection<?>)Class.forName("com.buildprint.schematic.SchematicManager").getMethod("snapshot").invoke(null);
			if (active.isEmpty()) return;
			var cache=Class.forName("com.buildprint.schematic.compare.DiffCache");
			var peek=cache.getMethod("peek",Class.forName("com.buildprint.schematic.LoadedSchematic"));
			var replace=cache.getMethod("replaceAfterSwap",peek.getParameterTypes()[0],peek.getReturnType());
			for (var item:active) {
				var old=peek.invoke(null,item);
				if (old!=null) replace.invoke(null,item,old);
			}
		} catch (ReflectiveOperationException | LinkageError e) {
			OrQol.LOGGER.warn("[ORQoL] Reload the schematic to refresh BuildPrint materials",e);
		}
	}
}
