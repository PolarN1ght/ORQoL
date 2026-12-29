package com.orqol.compat.projection;

import com.orqol.OrQol;
import java.lang.reflect.Method;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;

/** Track only BuildPrint's ground-box attempts for an exact Origin item. */
public final class GroundPull {
	private GroundPull() {}
	private record Failure(ItemStack box,int attempts,long until) {}
	public static final class Attempt {
		private int slot=-1;
		private ItemStack before=ItemStack.EMPTY;
	}
	private static final Failure[] failures=new Failure[36];
	private static String reason,last;
	private static long nextMessage;
	private static Method choose;

	public static void reset() {
		java.util.Arrays.fill(failures,null);
		last=null;
		nextMessage=0;
	}
	static void begin() {reason=null;}
	public static void note(String message) {
		if (BuildPrintPull.current()!=null) reason=message;
	}
	public static void blocked(LocalPlayer player) {
		if (BuildPrintPull.current()==null || player==null) return;
		var motion=player.getDeltaMovement();
		if (player.isPassenger() || player.isFallFlying() || player.getAbilities().flying) note("请先落地并离开坐骑");
		else if (player.isInWater() || player.isInLava()) note("请离开水面或岩浆");
		else if (!player.onGround()) note("请先落地");
		else if (motion.horizontalDistanceSqr()>=0.0064) note("正在移动，停下后自动取料");
		else if (!player.mayBuild()) note("当前无法放置潜影盒");
		else note("请检查 BuildPrint 的放盒取料设置");
	}
	static void explain(LocalPlayer player,String id,String label,boolean pending) {
		String why=reason!=null?reason:pending?"落盒取料暂不可用，请检查先前放出的盒子":"请检查随身盒开盒方式";
		long now=System.nanoTime();
		if (now<nextMessage && why.equals(last)) return;
		last=why;
		nextMessage=now+8_000_000_000L;
		OrQol.LOGGER.info("[ORQoL] BuildPrint carried pull waiting item={} pos={} reason={}",id,player.blockPosition(),why);
		ProjectionPlacement.hint(player,"随身盒中有"+label+"，"+why);
	}

	// Reuse the host's hazard, body, support, opening and pickup tests.
	// Its normal air-enabled search can prefer a floating box above the head
	// even when a supported neighbouring cell is available.
	public static Object supported(Object world,Object body) {
		try {
			if (choose==null) {
				var type=Class.forName("com.buildprint.client.carried.BoxSpot");
				choose=type.getMethod("choose",Class.forName(type.getName()+"$World"),Class.forName(type.getName()+"$Body"),boolean.class);
			}
			return choose.invoke(null,world,body,false);
		} catch (ReflectiveOperationException e) {return null;}
	}
	public static boolean cooling(LocalPlayer player,int slot) {
		if (BuildPrintPull.current()==null || slot<0 || slot>=36) return false;
		var attempt=BuildPrintPull.current().attempt();
		attempt.slot=slot;
		attempt.before=player.getInventory().getItem(slot).copy();
		var f=failures[slot];
		if (f==null) return false;
		if (!ItemStack.isSameItemSameComponents(f.box,player.getInventory().getItem(slot))) {
			failures[slot]=null;
			return false;
		}
		if (System.nanoTime()>=f.until) return false;
		note("上次取料未成功，稍后自动重试");
		return true;
	}
	// The host groups failures by way + kind + mod, across every shulker.
	// Isolate recoverable failures without changing its lost-box handling.
	public static boolean retry(BuildPrintPull.Request request,Object job,Object step) {
		if (request==null) return false;
		try {
			var drop=CraftMap.field(job,"drop");
			if (drop==null) return false;
			var player=request.owner();
			String phase=((Enum<?>)CraftMap.field(job,"phase")).name();
			var slot=(int)CraftMap.field(CraftMap.field(step,"store"),"slot");
			var at=(BlockPos)CraftMap.field(drop,"pos");
			var box=player.getInventory().getItem(slot);
			var type=CraftMap.field(drop,"box");
			int count=0;
			for (int i=0;i<36;i++) {
				var stack=player.getInventory().getItem(i);
				if (stack.getItem()==type) count+=stack.getCount();
			}
			boolean recovered=(phase.equals("PLACING") || phase.equals("PICKUP")) && player.level()==request.level()
				&& request.attempt().slot==slot && ItemStack.isSameItemSameComponents(request.attempt().before,box)
				&& box.getItem()==type && count>=(int)CraftMap.field(drop,"boxesBefore");
			OrQol.LOGGER.info("[ORQoL] BuildPrint carried pull failed item={} phase={} slot={} pos={} recovered={}",
				request.id(),phase,slot,at,recovered);
			if (!recovered) return false;
			var old=failures[slot];
			int attempts=old==null || !ItemStack.isSameItemSameComponents(old.box,box)?1:Math.min(4,old.attempts+1);
			failures[slot]=new Failure(box.copy(),attempts,System.nanoTime()+(1_000_000_000L<<attempts));
			return true;
		} catch (ReflectiveOperationException | RuntimeException e) {
			OrQol.LOGGER.warn("[ORQoL] Cannot verify shulker recovery",e);
			return false;
		}
	}
}
