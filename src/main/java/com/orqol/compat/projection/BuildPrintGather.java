package com.orqol.compat.projection;

import com.orqol.OrQol;
import com.orqol.crafting.BrowserItems;
import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** Only re-run the inventory half of Gathering while away from the placement.
 * BuildPrint still owns the tally, HUD, check marks, sort order and completion. */
public final class BuildPrintGather {
	private BuildPrintGather() {}
	private record Source(ClientPacketListener connection,ResourceKey<Level> dimension,Object checks) {}
	private static Source source;
	private static ResourceKey<Level> lastDimension;
	private static boolean refreshing,failed;

	public static void clear() {
		source=null;
		lastDimension=null;
	}
	public static void remember(Object checks,boolean local) {
		if (!local || refreshing || failed || source!=null && source.checks==checks) return;
		var mc=Minecraft.getInstance();
		if (mc.level==null || mc.getConnection()==null || !BrowserItems.active() || !BuildPrintOptions.blocks()) return;
		lastDimension=mc.level.dimension();
		source=new Source(mc.getConnection(),lastDimension,checks);
	}
	public static boolean changed(Minecraft mc) {
		if (mc.level==null || source==null) return false;
		var dimension=mc.level.dimension();
		if (dimension==lastDimension) return false;
		lastDimension=dimension;
		return true;
	}

	// No BuildPrint dependency on the compile classpath. Bind once, only on
	// the first trip. Never call update(), DiffCache or claim() from here.
	private static final class Host {
		static final Method OF,FEED,SAY,BUILD,CURRENT;
		static {
			try {
				var gathering=Class.forName("com.buildprint.client.materials.Gathering");
				OF=Class.forName("com.buildprint.client.materials.MaterialChecks").getMethod("of",String.class);
				BUILD=gathering.getMethod("build");
				CURRENT=gathering.getMethod("current");
				FEED=gathering.getDeclaredMethod("feed",OF.getReturnType(),BUILD.getReturnType());
				SAY=gathering.getDeclaredMethod("say",BUILD.getReturnType(),CURRENT.getReturnType());
				FEED.setAccessible(true);
				SAY.setAccessible(true);
			} catch (ReflectiveOperationException e) {throw new ExceptionInInitializerError(e);}
		}
	}
	public static boolean refreshAway(Minecraft mc,String key,boolean group) {
		var saved=source;
		if (saved==null) return false;
		if (key==null || mc.getConnection()!=saved.connection || !BrowserItems.active() || !BuildPrintOptions.blocks()) {
			clear();
			return false;
		}
		if (mc.level==null || saved.dimension==mc.level.dimension()) return false;
		try {
			var build=Host.BUILD.invoke(null);
			if (build==null || Host.OF.invoke(null,key)!=saved.checks) {clear();return false;}
			refreshing=true;
			// A null placement makes feed count the current inventory and local
			// stores without claiming work for this build in the wrong world.
			Host.FEED.invoke(null,saved.checks,null);
			Host.SAY.invoke(null,group?null:build,Host.CURRENT.invoke(null));
			return true;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			clear();
			failed=true;
			OrQol.LOGGER.warn("[ORQoL] Keeping native BuildPrint gathering",e);
			return false;
		} finally {
			refreshing=false;
		}
	}
}
