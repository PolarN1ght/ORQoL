package com.orqol.compat.projection;

import com.orqol.OrQol;
import com.orqol.compat.jade.ProjectionMaterials;
import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** BuildPrint's vanilla Map<Item,...> cannot distinguish two paper models. Keep a
 * separate snapshot per planner walk, using the exact same slots as placement. */
public final class BuildPrintHints {
	private static final Constructor<?> HINT, CHECK;
	static {
		Constructor<?> hint=null, check=null;
		try {
			String planner="com.buildprint.client.assist.NextBlockPlanner";
			var type=Class.forName(planner+"$Hint");
			hint=type.getDeclaredConstructor(BlockPos.class,Component.class,ItemStack.class,boolean.class,boolean.class);
			check=Class.forName(planner+"$Walk$Check").getDeclaredConstructor(type,boolean.class);
			check.setAccessible(true);
		} catch (ReflectiveOperationException ex) {
			OrQol.LOGGER.warn("[ORQoL] BuildPrint hint unavailable",ex);
		}
		HINT=hint;
		CHECK=check;
	}
	private final Map<String,ItemStack> items=new HashMap<>();
	private String hand;
	private boolean axe;
	public BuildPrintHints(Minecraft mc) {
		if (mc==null || mc.player==null) return;
		var inv=mc.player.getInventory();
		try {
			axe=BuildPrintOptions.axe() && ProjectionStrip.axeSlot(mc.player)>=0;
			for (int slot=0;slot<36;slot++) {
				var stack=inv.getItem(slot);
				String id=ProjectionMaterials.stockId(stack);
				if (id==null || !ProjectionMaterials.matches(stack,id) || !ProjectionPlacement.usable(inv,slot,true)) continue;
				items.putIfAbsent(id,stack);
				if (slot==inv.getSelectedSlot()) hand=id;
			}
			BuildPrintPull.find(mc.player,null,items);
		} catch (ReflectiveOperationException ex) { items.clear(); hand=null; }
	}
	private String material(String id) {
		if (!axe || items.containsKey(id)) return id;
		String raw=ProjectionRecipes.unstripped(id);
		return raw==null ? id : raw;
	}
	public boolean carries(String id,boolean last) {
		id=material(id);
		return last ? items.containsKey(id) : id.equals(hand);
	}
	public Object check(Minecraft mc,ProjectionPlacement.Target t,boolean last,boolean missingPass) {
		String target=ProjectionMaterials.id(t.desired());
		if (target==null || CHECK==null || HINT==null) return null;
		String id=material(target);
		try {
			var stack=items.get(id);
			var pos=t.pos().immutable();
			if (missingPass ? stack!=null : !carries(id,last)) return CHECK.newInstance(null,false);
			boolean nearby=!missingPass && mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos))<=
				mc.player.blockInteractionRange()*mc.player.blockInteractionRange();
			if (nearby) {
				var state=target.equals(id)?t.desired():ProjectionMaterials.sameAxis(t.desired(),id);
				if (state==null || ProjectionPlacement.support(mc,pos,state,stack,true,true)==null) return CHECK.newInstance(null,true);
			}
			var hint=HINT.newInstance(pos,Component.literal(ProjectionMaterials.name(id)),ProjectionMaterials.icon(id),false,missingPass);
			return CHECK.newInstance(hint,nearby);
		} catch (ReflectiveOperationException e) { return null; }
	}
}
