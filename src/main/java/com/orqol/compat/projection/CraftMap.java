package com.orqol.compat.projection;

import com.orqol.OrQol;
import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.client.gui.screens.Screen;

/** Read the optional host's decoded file or actual placement. Never alter
 * its selection, schematic, diff or material checks to make a sub-bill. */
final class CraftMap {
	private static final String ROOT="com.buildprint.schematic.";
	private static final Map<String,Integer> COLORS=colors();
	private static Map<String,Integer> colors() {
		var result=new HashMap<String,Integer>();
		try (var in=CraftMap.class.getResourceAsStream("/assets/orqol/mapart-colors.tsv");
				var lines=new BufferedReader(new InputStreamReader(Objects.requireNonNull(in),StandardCharsets.UTF_8))) {
			for (String s;(s=lines.readLine())!=null;) {
				int sep=s.indexOf('\t');
				result.put(s.substring(0,sep),Integer.parseInt(s.substring(sep+1)));
			}
		} catch (Exception e) { OrQol.LOGGER.warn("[ORQoL] MapArt swatches unavailable",e); }
		return Map.copyOf(result);
	}
	private static Object call(Object obj,String method) throws ReflectiveOperationException {
		return obj.getClass().getMethod(method).invoke(obj);
	}
	private static Class<?> type(String name) throws ClassNotFoundException {return Class.forName(ROOT+name);}
	static Object field(Object o,String key) throws ReflectiveOperationException {
		var f=o.getClass().getDeclaredField(key);
		f.setAccessible(true);
		return f.get(o);
	}
	static Map<String,Integer> bill(Screen screen) throws ReflectiveOperationException {
		Map<String,Integer> targets=new TreeMap<>();
		Object list=field(screen,"list");
		if (list==null || Boolean.TRUE.equals(field(screen,"reading"))) return targets;
		if (field(screen,"loaded")!=null && field(screen,"group")==null) {
			var live=screen.getClass().getDeclaredMethod("computeLoadedList");
			live.setAccessible(true);
			list=live.invoke(screen);
		}
		var checks=field(screen,"checks");
		var done=(Set<?>)field(checks,"done");
		var removed=(Set<?>)field(checks,"removed");
		var entries=(List<?>)list.getClass().getMethod("allEntries").invoke(list);
		if (entries.isEmpty()) return targets;
		var type=entries.getFirst().getClass();
		var get=list.getClass().getMethod("toGet",type);
		var extra=type.getMethod("extra");
		var entity=type.getMethod("entity");
		var container=type.getMethod("container");
		var block=type.getMethod("blockId");
		for (var row:entries) {
			if ((boolean)extra.invoke(row) || (boolean)entity.invoke(row) || (boolean)container.invoke(row)) continue;
			String id=(String)block.invoke(row);
			if (done.contains(id) || removed.contains(id)) continue;
			int n=(int)get.invoke(list,row);
			if (n>0) targets.merge(id,n,Math::addExact);
		}
		return targets;
	}
	private record Paint(int rgb,Map<String,Integer> items) {}
	static int placedX(String rotation,int w,int l,int x,int mz) {
		return switch (rotation) {case "CW_90"->l-1-mz;case "CW_180"->w-1-x;case "CW_270"->mz;default->x;};
	}
	static int placedZ(String rotation,int w,int l,int x,int mz) {
		return switch (rotation) {case "CW_90"->x;case "CW_180"->l-1-mz;case "CW_270"->w-1-x;default->mz;};
	}

	static CraftArea read(Screen screen,Map<String,Integer> bill) {
		try {
			Object loaded=field(screen,"loaded");
			Object schematic=loaded==null ? field(screen,"decoded") : call(loaded,"schematic");
			if (schematic==null || field(screen,"group")!=null) return null;
			return collect(screen,loaded,schematic,bill);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			OrQol.LOGGER.warn("[ORQoL] Area preview unavailable for this material list",e);
			return null;
		}
	}
	@SuppressWarnings("unchecked")
	private static CraftArea collect(Screen screen,Object loaded,Object schematic,Map<String,Integer> bill)
			throws ReflectiveOperationException {
		int w=(int)call(schematic,"width"),l=(int)call(schematic,"length");
		if ((long)call(schematic,"blockCount")>2_000_000L) return null;
		Object p=loaded==null ? null : call(loaded,"placement");
		boolean flipped=p!=null && (boolean)field(p,"flipped");
		String rotation=p==null ? "NONE" : ((Enum<?>)field(p,"rotation")).name();
		int ox=p==null ? 0 : (int)field(p,"originX"),oz=p==null ? 0 : (int)field(p,"originZ");
		boolean swapped=rotation.equals("CW_90") || rotation.equals("CW_270");
		boolean layer=p!=null && (boolean)field(screen,"layerOnly") && (boolean)call(loaded,"sliceEnabled");
		String axis=layer ? ((Enum<?>)call(loaded,"sliceAxis")).name() : "";
		int lo=layer ? (int)call(loaded,"sliceLevel") : 0;
		int hi=layer ? lo+(int)call(loaded,"sliceThickness") : Integer.MAX_VALUE;
		var key=List.of(loaded==null ? Objects.toString(field(screen,"filePath"),"") : loaded,
				loaded==null ? 0 : call(p,"version"),axis,lo,hi,w,l,call(schematic,"height"));
		var area=new CraftArea(key,swapped?l:w,swapped?w:l,ox,oz,loaded!=null);
		if (loaded!=null) area.grid=new PrintArea.Grid(area,loaded,p,schematic,w,l,rotation,flipped);
		Object diff=loaded==null ? null : type("compare.DiffCache").getMethod("get",type("LoadedSchematic")).invoke(null,loaded);
		var status=type("compare.SchematicDiff").getMethod("status",int.class,int.class,int.class);
		var refType=type("model.BlockStateRef");
		var count=type("compare.ItemsPerCell").getMethod("of",refType);
		var flow=type("compare.LiquidCells").getMethod("flowing",refType);
		var material=type("compare.MaterialList").getDeclaredMethod("asMaterials",Map.class);
		material.setAccessible(true);
		var blocks=call(schematic,"blocks");
		Class<?> sectionType=type("model.SchematicBlocks$SectionConsumer"),cellType=type("model.PalettedSection$CellConsumer");
		var nonAir=type("model.PalettedSection").getMethod("forEachNonAir",cellType);
		Map<Object,Paint> palette=new HashMap<>();
		var left=new HashMap<>(bill);
		int[] base=new int[3];
		Object cell=Proxy.newProxyInstance(cellType.getClassLoader(),new Class[]{cellType},(proxy,method,args)->{
			int x=base[0]+(int)args[0],y=base[1]+(int)args[1],z=base[2]+(int)args[2];
			int mz=flipped?l-1-z:z;
			int u=placedX(rotation,w,l,x,mz),v=placedZ(rotation,w,l,x,mz);
			int level=switch (axis) {case "X"->u;case "Z"->v;default->y;};
			if (level<lo || level>=hi) return null;
			var ref=args[3];
			var paint=palette.get(ref);
			if (paint==null) {
				String id=BuildPrintOptions.material(ref);
				if (id.equals("minecraft:bubble_column")) id="minecraft:water";
				int n=(boolean)flow.invoke(null,ref) ? 0 : (int)count.invoke(null,ref);
				Map<String,Integer> ids=n>0 ? (Map<String,Integer>)material.invoke(null,Map.of(id,n)) : Map.of();
				paint=new Paint(COLORS.getOrDefault(id,0x8493a1),ids);
				palette.put(ref,paint);
			}
			String mark=diff==null?"UNKNOWN":((Enum<?>)status.invoke(diff,x,y,z)).name();
			boolean owed=!mark.equals("CORRECT") && !mark.equals("WRONG_STATE") && !mark.equals("EXTRA");
			area.put(u,y,v,paint.rgb,false,Map.of());
			if (area.grid!=null) area.grid.put(x,y,z,paint.items);
			if (owed) for (var e:paint.items.entrySet()) {
				Integer n=left.get(e.getKey());
				if (n==null) continue;
				if (n<e.getValue()) throw new IllegalStateException("Placement totals changed");
				left.put(e.getKey(),n-e.getValue());
				area.put(u,y,v,paint.rgb,true,Map.of(e.getKey(),e.getValue()));
			}
			return null;
		});
		Object section=Proxy.newProxyInstance(sectionType.getClassLoader(),new Class[]{sectionType},(proxy,method,args)->{
			for (int i=0;i<3;i++) base[i]=16*(int)args[i];
			nonAir.invoke(args[3],cell);
			return null;
		});
		blocks.getClass().getMethod("forEachSection",sectionType).invoke(blocks,section);
		if (left.values().stream().anyMatch(n->n!=0)) return null;
		return area;
	}
}
