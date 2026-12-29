package com.orqol.compat.projection;

import com.orqol.OrQol;
import com.orqol.compat.jade.ProjectionMaterials;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.lang.reflect.Method;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;

/** Session-only print selection. Never overwrite the host's focus, diff or saved placement. */
public final class PrintArea {
	private PrintArea() {}
	static net.minecraft.network.chat.Component tr(String key,Object... args) {
		return net.minecraft.network.chat.Component.translatable("orqol.print."+key,args);
	}
	public static void clientTick(Minecraft mc) {
		tick(mc);
		NearbyStock.tick(mc);
	}
	private static volatile View view;
	private static volatile int revision;
	private static Object player,world;
	private static boolean paused;
	private static int refresh;
	private static PrintProgress progress;
	public static PrintProgress.Counts counts() { return progress==null?null:progress.counts; }
	public static boolean active() { return view!=null; }
	public static int revision() { return revision; }
	public static View snapshot() { return view; }
	public static boolean visible(Object loaded) {
		var v=view;
		return v==null || v.grid.loaded==loaded;
	}
	public static boolean allows(int x,int y,int z) {
		var v=view;
		return v==null || v.world(x,y,z);
	}
	public static boolean allows(BlockPos pos) { return view==null || allows(pos.getX(),pos.getY(),pos.getZ()); }
	public static boolean local(int x,int y,int z) {
		var v=view;
		return v==null || v.local(x,y,z);
	}

	// Frozen after CraftMap has checked the host's counts. Store blueprint
	// coordinates so ghost meshes and progress use the same cells as BuildPrint.
	static final class Grid {
		final Object loaded,placement,schematic;
		final int version,id,ox,oy,oz,w,l;
		final String rotation;
		final boolean flipped;
		final Method get,versionOf,model;
		final Long2ObjectOpenHashMap<Map<String,Integer>> cells=new Long2ObjectOpenHashMap<>();
		Grid(CraftArea area,Object loaded,Object placement,Object schematic,int w,int l,String rotation,boolean flipped)
				throws ReflectiveOperationException {
			this.loaded=loaded;
			this.placement=placement;
			this.schematic=schematic;
			this.w=w;
			this.l=l;
			this.rotation=rotation;
			this.flipped=flipped;
			ox=area.originX;
			oy=(int)CraftMap.field(placement,"originY");
			oz=area.originZ;
			id=(int)loaded.getClass().getMethod("id").invoke(loaded);
			get=Class.forName("com.buildprint.schematic.SchematicManager").getMethod("get",int.class);
			model=loaded.getClass().getMethod("schematic");
			versionOf=placement.getClass().getMethod("version");
			version=(int)versionOf.invoke(placement);
		}
		boolean attached() throws ReflectiveOperationException {return get.invoke(null,id)==loaded;}
		boolean current() throws ReflectiveOperationException {
			return model.invoke(loaded)==schematic && version==(int)versionOf.invoke(placement);
		}
		long index(int x,int y,int z) { return ((long)y*l+z)*w+x; }
		int u(int x,int z) {return CraftMap.placedX(rotation,w,l,x,flipped?l-1-z:z);}
		int v(int x,int z) {return CraftMap.placedZ(rotation,w,l,x,flipped?l-1-z:z);}
		void put(int x,int y,int z,Map<String,Integer> items) {
			if (items.isEmpty()) return;
			cells.put(index(x,y,z),items);
		}
	}

	static final class Selection {
		final Grid grid;
		final CraftArea.Rect rect;
		final LongArrayList positions=new LongArrayList();
		final Set<Map<String,Integer>> recipes=new HashSet<>();
		Selection(Grid g,CraftArea.Rect r) {
			grid=g;
			rect=r;
			for (var it=g.cells.long2ObjectEntrySet().fastIterator();it.hasNext();) {
				var entry=it.next();
				long n=entry.getLongKey();
				int x=(int)(n%g.w),z=(int)(n/g.w%g.l);
				if (!r.contains(g.u(x,z),g.v(x,z))) continue;
				positions.add(n);
				recipes.add(entry.getValue());
			}
		}
	}

	// A renderer worker retains this snapshot for the entire mesh build.
	public static final class View {
		final Grid grid;
		final CraftArea.Rect rect;
		final Selection selection;
		final Set<Map<String,Integer>> ready;
		private View(Selection selection,Set<Map<String,Integer>> ready) {
			this.selection=selection;
			grid=selection.grid;
			rect=selection.rect;
			this.ready=ready;
		}
		private boolean world(int wx,int wy,int wz) {
			int u=wx-grid.ox,v=wz-grid.oz;
			if (!rect.contains(u,v)) return false;
			int x=switch(grid.rotation) {case "CW_90"->v;case "CW_180"->grid.w-1-u;case "CW_270"->grid.w-1-v;default->u;};
			int mz=switch(grid.rotation) {case "CW_90"->grid.l-1-u;case "CW_180"->grid.l-1-v;case "CW_270"->u;default->v;};
			return ready.contains(grid.cells.get(grid.index(x,wy-grid.oy,grid.flipped?grid.l-1-mz:mz)));
		}
		public boolean local(int x,int y,int z) {
			return rect.contains(grid.u(x,z),grid.v(x,z)) && ready.contains(grid.cells.get(grid.index(x,y,z)));
		}
	}
	public interface Ghost { void orqol$area(View view); }

	static boolean linked(CraftArea area) {
		return view!=null && area!=null && area.grid!=null && area.grid.loaded==view.grid.loaded;
	}
	static boolean selected(CraftArea area) { return linked(area) && area.selection.equals(view.rect); }
	static CraftArea.Rect printing(CraftArea area) { return !paused && linked(area)?view.rect:null; }
	static void follow(CraftArea area) { if (linked(area)) select(area,area.selection); }
	static void select(CraftArea area,CraftArea.Rect rect) {
		var mc=Minecraft.getInstance();
		if (area.grid==null || rect==null || mc.player==null || mc.level==null) return;
		player=mc.player;
		world=mc.level;
		attachmentFailed=false;
		paused=false;
		view=new View(new Selection(area.grid,rect),new HashSet<>());
		progress=new PrintProgress();
		revision++;
		refresh=0;
		tick(mc);
		if (view!=null && !paused) mc.player.sendOverlayMessage(PrintArea.tr("range",area.originX+rect.x(),area.originX+rect.x2(),
			area.originZ+rect.z(),area.originZ+rect.z2()));
	}
	public static void clear() {
		if (view!=null) revision++;
		view=null;
		progress=null;
		attachmentFailed=false;
		paused=false;
		player=null;
		world=null;
	}
	private static void pause(Minecraft mc) {
		if (paused) return;
		// Do not let a stale area silently turn into an unrestricted printer.
		paused=true;
		view=new View(view.selection,new HashSet<>());
		progress=null;
		revision++;
		mc.player.sendOverlayMessage(PrintArea.tr("reset"));
	}
	private static void add(Map<String,Integer> stock,ItemStack stack,boolean packed) {
		String id=ProjectionRecipes.itemId(stack);
		if (id.isEmpty()) return;
		if (!packed && ProjectionMaterials.stockId(stack)!=null && !ProjectionMaterials.matches(stack,id)) return;
		stock.merge(id,stack.getCount(),Integer::sum);
	}
	private static boolean stocked(Map<String,Integer> need,Map<String,Integer> have,boolean axe) {
		for (var entry:need.entrySet()) {
			String id=entry.getKey();
			if (have.getOrDefault(id,0)>=entry.getValue()) continue;
			String raw=axe?ProjectionRecipes.unstripped(id):null;
			if (raw==null || have.getOrDefault(raw,0)<entry.getValue()) return false;
		}
		return true;
	}
	// A broken host query must leave the printer paused, never unrestricted.
	private static boolean attachmentFailed;
	static void tick(Minecraft mc) {
		var old=view;
		if (old==null) return;
		if (mc.player!=player || mc.level!=world || !BuildPrintRecipes.active()) { clear(); return; }
		if (attachmentFailed) return;
		try {
			if (!old.grid.attached()) { clear(); return; }
			if (paused) return;
			if (!old.grid.current()) { pause(mc); return; }
			if (--refresh>0) {progress.tick(old);return;}
			refresh=4;
			var stock=new HashMap<String,Integer>();
			var inv=mc.player.getInventory();
			for (int i=0;i<36;i++) {
				var stack=inv.getItem(i);
				if (stack.isEmpty() || !ProjectionPlacement.usable(inv,i,true)) continue;
				add(stock,stack,false);
				if (!BuildPrintPull.shulker(stack)) continue;
				var contents=stack.get(DataComponents.CONTAINER);
				if (contents!=null) contents.nonEmptyItemCopyStream().forEach(s->add(stock,s,true));
			}
			boolean axe=BuildPrintOptions.axe() && ProjectionStrip.axeSlot(mc.player)>=0;
			var ready=new HashSet<Map<String,Integer>>();
			for (var need:old.selection.recipes) if (stocked(need,stock,axe)) ready.add(need);
			if (!ready.equals(old.ready)) {
				view=new View(old.selection,ready);
				revision++;
			}
			progress.tick(view);
		} catch (ReflectiveOperationException | RuntimeException e) {
			attachmentFailed=true;
			OrQol.LOGGER.warn("[ORQoL] Could not update print area",e);
			pause(mc);
		}
	}
}
