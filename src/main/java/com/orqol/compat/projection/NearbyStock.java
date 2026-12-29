package com.orqol.compat.projection;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Session-only observations of physical containers. A screen title or the
 * current crosshair alone is never evidence of a container's identity. */
public final class NearbyStock {
	private NearbyStock() {}
	private static final long TTL=java.util.concurrent.TimeUnit.MINUTES.toNanos(30);
	private static final int RANGE=16;
	private static final Map<BlockPos,Snapshot> boxes=new LinkedHashMap<>();
	private static ClientLevel level;
	private static LocalPlayer owner;
	private static Site pending,opened;
	private static long until;
	private static AbstractContainerMenu menu;
	private static boolean confirmed;
	private static int refresh;

	record Site(BlockPos key,BlockPos pos,Block block,BlockEntity entity,BlockEntity other,int slots) {
		boolean matches(AbstractContainerMenu m) {
			if (block instanceof ShulkerBoxBlock) return m instanceof ShulkerBoxMenu;
			if (slots>0) return m instanceof ChestMenu chest && chest.getRowCount()*9==slots;
			return false;
		}
		boolean valid(Minecraft mc) {
			return equals(site(mc,pos)) && (entity==null || !entity.isRemoved()) && (other==null || !other.isRemoved());
		}
	}
	record Snapshot(Site site,Map<String,Integer> direct,Map<String,Integer> nested,Map<String,Integer> space,
			Map<String,Integer> limits,int free,long time) {}
	private static Site site(Minecraft mc,BlockPos pos) {
		if (mc.level==null || !mc.level.hasChunkAt(pos)) return null;
		var state=mc.level.getBlockState(pos);
		Block b=state.getBlock();
		if (b!=Blocks.CHEST && b!=Blocks.BARREL && !(b instanceof ShulkerBoxBlock)) return null;
		var be=mc.level.getBlockEntity(pos);
		if (be==null) return null;
		if (b==Blocks.CHEST && state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE) {
			var second=pos.relative(ChestBlock.getConnectedDirection(state));
			if (!mc.level.hasChunkAt(second)) return null;
			var pair=mc.level.getBlockState(second);
			var other=mc.level.getBlockEntity(second);
			if (!pair.is(b) || other==null || pair.getValue(ChestBlock.TYPE)==ChestType.SINGLE ||
					!second.relative(ChestBlock.getConnectedDirection(pair)).equals(pos)) return null;
			return new Site(pos.compareTo(second)<0 ? pos : second,pos,b,be,other,54);
		}
		return new Site(pos,pos,b,be,null,27);
	}

	private static void reset() {
		owner=null;
		level=null;
		pending=opened=null;
		menu=null;
		confirmed=false;
		boxes.clear();
	}
	static void tick(Minecraft mc) {
		if (level==null) return;
		if (mc.level!=level || mc.player!=owner || !owner.isAlive() || !BuildPrintRecipes.active()) {reset();return;}
		if (menu!=null && menu!=owner.containerMenu) {opened=null;menu=null;confirmed=false;}
		if (pending!=null && System.nanoTime()>until) pending=null;
		if (++refresh%5==0) capture(mc);
	}
	public static void used(Minecraft mc,BlockPos pos) {
		if (mc.level!=level || mc.player!=owner) reset();
		pending=null;
		if (mc.level==null || mc.player==null || !BuildPrintRecipes.active()) return;
		pending=site(mc,pos.immutable());
		if (pending==null) return;
		owner=mc.player;
		level=mc.level;
		until=System.nanoTime()+2_000_000_000L;
	}
	public static void opened(Minecraft mc,int id) {
		opened=null;
		menu=null;
		confirmed=false;
		var candidate=pending;
		pending=null;
		if (candidate==null || mc.level!=level || mc.player!=owner || System.nanoTime()>until
				|| owner.containerMenu.containerId!=id || !candidate.matches(owner.containerMenu) || !candidate.valid(mc)) return;
		menu=owner.containerMenu;
		opened=candidate;
	}
	public static void synced(Minecraft mc,int id) {
		if (menu!=null && menu.containerId==id && owner==mc.player && owner.containerMenu==menu && mc.level==level) {
			confirmed=true;
			capture(mc);
		}
	}
	public static void closed(Minecraft mc) {
		capture(mc);
		menu=null;
		confirmed=false;
		opened=null;
	}
	static Site current(Minecraft mc) {
		return confirmed && mc.level==level && owner==mc.player && owner.containerMenu==menu ? opened : null;
	}
	static void capture(Minecraft mc) {
		var site=current(mc);
		if (site==null || site.slots==0 || !site.valid(mc)) return;
		var items=new HashMap<String,Integer>();
		var packed=new HashMap<String,Integer>();
		var space=new HashMap<String,Integer>();
		var limits=new HashMap<String,Integer>();
		int free=0;
		for (int i=0;i<site.slots;i++) {
			var slot=menu.getSlot(i);
			if (!slot.hasItem()) free++;
			if (!slot.hasItem() || slot.container==owner.getInventory() || !slot.mayPickup(owner)) continue;
			var stack=slot.getItem();
			String id=ProjectionRecipes.usableStock(stack);
			if (!id.isEmpty()) {
				items.merge(id,stack.getCount(),Integer::sum);
				int limit=Math.max(1,Math.min(slot.getMaxStackSize(stack),stack.getMaxStackSize()));
				limits.merge(id,limit,Math::min);
				if (slot.mayPlace(stack) && limit>stack.getCount()) space.merge(id,limit-stack.getCount(),Integer::sum);
			}
			if (stack.getItem() instanceof BlockItem b && b.getBlock() instanceof ShulkerBoxBlock) {
				var contents=stack.get(DataComponents.CONTAINER);
				if (contents!=null) contents.nonEmptyItemCopyStream().forEach(s->{
					String child=ProjectionRecipes.usableStock(s);
					if (!child.isEmpty()) packed.merge(child,s.getCount(),Integer::sum);
				});
			}
		}
		long now=System.nanoTime();
		// A new visit must not evict a still-valid box in the middle of a long job.
		if (boxes.size()>=128 && !boxes.containsKey(site.key)) prune(mc,now);
		boxes.put(site.key,new Snapshot(site,Map.copyOf(items),Map.copyOf(packed),Map.copyOf(space),Map.copyOf(limits),free,now));
	}
	private static void prune(Minecraft mc,long now) {
		boxes.values().removeIf(s->now-s.time>TTL || !s.site.valid(mc));
	}
	static List<Snapshot> nearby(Minecraft mc) {
		if (boxes.isEmpty() || mc.level!=level || owner!=mc.player || !BuildPrintRecipes.active()) return List.of();
		prune(mc,System.nanoTime());
		var eye=owner.getEyePosition();
		return boxes.values().stream().filter(s->s.site.pos.distToCenterSqr(eye)<=RANGE*RANGE)
			.sorted(Comparator.comparingDouble(s->s.site.pos.distToCenterSqr(eye))).toList();
	}
	public static Map<String,Integer> totals() {
		var mc=Minecraft.getInstance();
		capture(mc);
		Map<String,Integer> counts=new HashMap<>();
		for (var box:nearby(mc)) {
			box.direct.forEach((k,v)->counts.merge(k,v,Integer::sum));
			box.nested.forEach((k,v)->counts.merge(k,v,Integer::sum));
		}
		return counts;
	}
}
