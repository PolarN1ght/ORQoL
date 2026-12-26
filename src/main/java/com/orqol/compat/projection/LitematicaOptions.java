package com.orqol.compat.projection;

import com.google.common.collect.ImmutableList;
import com.orqol.OrQol;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleProxies;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import net.minecraft.client.Minecraft;

/** Native MaLiLib booleans owned by Litematica's Generic list. No host types in the OR+ class path. */
public final class LitematicaOptions {
	private LitematicaOptions() {}
	private static MethodHandle blockValue, coralValue;
	private static boolean read(MethodHandle getter) {
		if (getter==null) return true;
		try { return (boolean)getter.invokeExact(); }
		catch (Throwable t) {
			if (t instanceof Error error && !(error instanceof LinkageError)) throw error;
			return false;
		}
	}
	public static boolean blocks() { return read(blockValue); }
	public static boolean coral() { return read(coralValue); }

	public static ImmutableList<?> extend(ImmutableList<?> options) {
		try {
			var type=Class.forName("fi.dy.masa.malilib.config.options.ConfigBoolean");
			var create=type.getConstructor(String.class,boolean.class);
			var name=type.getMethod("getName");
			var apply=type.getMethod("apply",String.class);
			var value=MethodHandles.publicLookup().unreflect(type.getMethod("getBooleanValue"));
			var blocks=create.newInstance("orplusOriginBlocks",true);
			var coral=create.newInstance("orplusCoralCare",true);
			apply.invoke(blocks,"orqol.litematica");
			apply.invoke(coral,"orqol.litematica");
			var callback=Class.forName("fi.dy.masa.malilib.interfaces.IValueChangeCallback");
			var register=type.getMethod("setValueChangeCallback",callback);
			register.invoke(blocks,listener(callback,"blocksChanged"));
			register.invoke(coral,listener(callback,"coralChanged"));
			var result=ImmutableList.builder();
			boolean added=false;
			for (Object row:options) {
				result.add(row);
				if (!added && type.isInstance(row) && "easyPlaceMode".equals(name.invoke(row))) {
					result.add(blocks).add(coral);
					added=true;
				}
			}
			if (!added) result.add(blocks).add(coral);
			blockValue=value.bindTo(blocks);
			coralValue=value.bindTo(coral);
			return result.build();
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			OrQol.LOGGER.warn("[ORQoL] Could not add Litematica options",e);
			return options;
		}
	}
	private static Object listener(Class<?> callback,String name) throws ReflectiveOperationException {
		var handle=MethodHandles.lookup().findStatic(LitematicaOptions.class,name,MethodType.methodType(void.class,Object.class));
		return MethodHandleProxies.asInterfaceInstance(callback,handle);
	}
	private static void coralChanged(Object option) {
		if (!coral()) CoralCare.cancelLitematica();
	}
	private static void blocksChanged(Object option) {
		var mc=Minecraft.getInstance();
		if (mc==null || mc.level==null || mc.player==null) return;
		// Rebuild the projection, never the real world. Leave placement positions and selections intact.
		try {
			var data=Class.forName("fi.dy.masa.litematica.data.DataManager");
			var manager=data.getMethod("getSchematicPlacementManager").invoke(null);
			var placements=(List<?>)manager.getClass().getMethod("getAllSchematicsPlacements").invoke(manager);
			var mark=manager.getClass().getMethod("markChunksForRebuild",
				Class.forName("fi.dy.masa.litematica.schematic.placement.SchematicPlacement"));
			for (Object placement:placements) mark.invoke(manager,placement);
			var materials=data.getMethod("getMaterialList").invoke(null);
			if (materials!=null) materials.getClass().getMethod("reCreateMaterialList").invoke(materials);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			OrQol.LOGGER.warn("[ORQoL] Reload the schematic to refresh Litematica materials",e);
		}
	}
}
