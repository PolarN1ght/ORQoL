package com.orqol.compat.projection;

import com.orqol.OrQol;
import com.orqol.compat.jade.ProjectionMaterials;
import java.lang.reflect.Method;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Preserve the Origin identity through BuildPrint's Item-only pull API.
 * The host owns the box, menu clicks, recovery and placement throttle. */
public final class BuildPrintPull {
	private BuildPrintPull() {}
	public record Request(String id,LocalPlayer owner,ClientLevel level,GroundPull.Attempt attempt) {
		public Request(String id,LocalPlayer owner,ClientLevel level) {this(id,owner,level,new GroundPull.Attempt());}
		public boolean valid(LocalPlayer player) {
			return player==owner && player.level()==level && player.isAlive() && !player.isSpectator()
				&& BuildPrintRecipes.active() && enabled() && player.containerMenu instanceof ShulkerBoxMenu
				&& player.containerMenu.getCarried().isEmpty();
		}
	}
	// Only set while synchronously planning a pull or selecting slots in
	// its own menu. The job carries its request across intervening ticks.
	private static Request current;
	private static boolean warned;
	public static Request current() {return current;}
	public static void during(Request request,Runnable action) {
		var previous=current;
		current=request;
		try {action.run();}
		finally {current=previous;}
	}
	private static final class Host {
		static final Method ENABLED,PULL,READY,BUSY;
		static {
			try {
				var pull=Class.forName("com.buildprint.client.carried.CarriedPull");
				ENABLED=pull.getMethod("enabled");
				BUSY=pull.getMethod("busy");
				PULL=pull.getMethod("pull",Minecraft.class,LocalPlayer.class,Item.class);
				READY=Class.forName("com.buildprint.client.net.InventoryClicks").getMethod("ready",LocalPlayer.class);
			} catch (ReflectiveOperationException e) {throw new ExceptionInInitializerError(e);}
		}
	}
	private static void unavailable(Throwable e) {
		if (!warned) {
			warned=true;
			OrQol.LOGGER.warn("[ORQoL] BuildPrint carried pull unavailable",e);
		}
	}
	private static boolean enabled() {
		try {return !warned && (boolean)Host.ENABLED.invoke(null);}
		catch (ReflectiveOperationException | LinkageError e) {unavailable(e);return false;}
	}
	public static boolean shulker(ItemStack stack) {
		return stack.getItem() instanceof BlockItem b && b.getBlock() instanceof ShulkerBoxBlock;
	}
	// A box preview can have just the unique carrier/model pair. A live
	// menu must confirm the real placeable Polymer stack before taking it.
	static ItemStack find(LocalPlayer player,String wanted,Map<String,ItemStack> hints) throws ReflectiveOperationException {
		if (!enabled()) return ItemStack.EMPTY;
		var inv=player.getInventory();
		for (int i=0;i<36;i++) {
			var box=inv.getItem(i);
			if (!shulker(box) || !ProjectionPlacement.usable(inv,i,true)) continue;
			var contents=box.get(DataComponents.CONTAINER);
			if (contents==null) continue;
			var it=contents.nonEmptyItemCopyStream().iterator();
			while (it.hasNext()) {
				var stack=it.next();
				String id=ProjectionMaterials.stockId(stack);
				if (id==null) continue;
				if (id.equals(wanted)) return stack;
				if (hints!=null) hints.putIfAbsent(id,stack);
			}
		}
		return ItemStack.EMPTY;
	}
	static boolean request(Minecraft mc,BlockState state) {
		var p=mc.player;
		String id=ProjectionMaterials.id(state);
		if (id==null || current!=null || !p.isAlive() || p.isUsingItem()) return false;
		try {
			var sample=find(p,id,null);
			if (sample.isEmpty()) return false;
			var inv=p.getInventory();
			if (inv.getFreeSlot()<0) {
				ProjectionPlacement.hint(p,"随身潜影盒中有"+ProjectionMaterials.label(state)+"，请先腾出背包空位");
				return true;
			}
			// Never queue a retry containing only the vanilla carrier.
			if (!(boolean)Host.READY.invoke(null,p)) return true;
			GroundPull.begin();
			current=new Request(id,p,mc.level);
			Object result;
			try {result=Host.PULL.invoke(null,mc,p,sample.getItem());}
			finally {current=null;}
			if (!(boolean)Host.BUSY.invoke(null))
				GroundPull.explain(p,id,ProjectionMaterials.label(state),"PENDING".equals(((Enum<?>)result).name()));
			return true;
		} catch (ReflectiveOperationException | LinkageError e) {unavailable(e);return false;}
	}
}
