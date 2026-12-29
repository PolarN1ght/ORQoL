package com.orqol.compat.projection;

import com.orqol.OrQol;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Only the construction HUD gets these totals. Material lists, collection,
 * saved records and completion still use the full, unmodified diff. */
public final class PrintProgress {
	public record Counts(int total,int done,int stocked,int missing,int wrong,int unknown,List<Object> lines) {}
	Counts counts;
	private Object diff;
	private PrintArea.View sampling;
	private Method lookup,status,generation;
	private Constructor<?> stat;
	private int next,done,stocked,missing,wrong,unknown,delay;
	private long seen;
	private boolean failed;

	private void line(List<Object> lines,int color,String label,int count) throws ReflectiveOperationException {
		if (count>0) lines.add(stat.newInstance(color,PrintArea.tr(label,count).getString()));
	}
	void tick(PrintArea.View current) {
		if (failed || next==0 && sampling==current && --delay>0) return;
		try {
			if (lookup==null) {
				var cache=Class.forName("com.buildprint.schematic.compare.DiffCache");
				lookup=cache.getMethod("get",current.grid.loaded.getClass());
				status=lookup.getReturnType().getMethod("status",int.class,int.class,int.class);
				generation=lookup.getReturnType().getMethod("generation");
				stat=Class.forName("com.buildprint.client.render.BuildStatusHud$Stat").getDeclaredConstructor(int.class,String.class);
				stat.setAccessible(true);
			}
			if (next==0) {
				delay=8;
				var source=lookup.invoke(null,current.grid.loaded);
				long serial=(long)generation.invoke(source);
				if (sampling==current && diff==source && seen==serial) return;
				diff=source;
				seen=serial;
				sampling=current;
				done=stocked=missing=wrong=unknown=0;
			}
			// Bound work on a large selection, and publish only complete scans.
			var g=sampling.grid;
			var positions=sampling.selection.positions;
			int total=positions.size(),end=Math.min(total,next+8192);
			while (next<end) {
				long n=positions.getLong(next++);
				int x=(int)(n%g.w),z=(int)(n/g.w%g.l),y=(int)(n/g.w/g.l);
				var state=(Enum<?>)status.invoke(diff,x,y,z);
				switch (state.name()) {
					case "CORRECT" -> done++;
					case "WRONG_BLOCK","WRONG_STATE" -> wrong++;
					case "UNKNOWN" -> unknown++;
					default -> {
						if (sampling.ready.contains(g.cells.get(n))) stocked++;
						else missing++;
					}
				}
			}
			if (next<total) return;
			next=0;
			var lines=new ArrayList<Object>();
			line(lines,0xff68e7c2,"stocked",stocked);
			line(lines,0xffffc47a,"missing",missing);
			line(lines,0xffff9184,"wrong",wrong);
			line(lines,0xffb0c2d7,"unknown",unknown);
			counts=new Counts(total,done,stocked,missing,wrong,unknown,List.copyOf(lines));
		} catch (ReflectiveOperationException | RuntimeException e) {
			failed=true;
			counts=null;
			OrQol.LOGGER.warn("[ORQoL] Print area HUD unavailable",e);
		}
	}
}
