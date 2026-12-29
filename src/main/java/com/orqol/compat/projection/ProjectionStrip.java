package com.orqol.compat.projection;

import com.orqol.compat.jade.ProjectionMaterials;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** BuildPrint handles vanilla logs itself. Polymer logs share a note block,
 * so wait for the server to identify our exact placement before using an axe. */
public final class ProjectionStrip {
	private ProjectionStrip() {}
	private static final long TIMEOUT=2_000_000_000L;
	private record Attempt(ClientLevel level,LocalPlayer player,BlockPos pos,BlockState raw,BlockState target) {}
	private static Attempt pending;
	private static boolean confirmed,clicked;
	private static long deadline;

	public static boolean busy() {return pending!=null;}
	public static void clear() {pending=null;}
	private static boolean axe(ItemStack stack) {
		return !stack.isEmpty() && !stack.isBroken() && stack.is(ItemTags.AXES);
	}
	static int axeSlot(LocalPlayer p) throws ReflectiveOperationException {
		var inv=p.getInventory();
		for (int slot=0;slot<36;slot++) {
			var stack=inv.getItem(slot);
			if (axe(stack) && ProjectionPlacement.usable(inv,slot,true) && ProjectionPlacement.canHold(p,slot,true)
					&& !p.getCooldowns().isOnCooldown(stack)) return slot;
		}
		return -1;
	}
	static BlockState material(Minecraft mc,BlockState desired) {
		String raw=ProjectionRecipes.unstripped(ProjectionMaterials.id(desired));
		if (raw==null || mc==null || mc.player==null) return desired;
		var p=mc.player;
		try {
			if (ProjectionPlacement.find(p,desired,true)>=0) return desired;
			if (!BuildPrintPull.find(p,ProjectionMaterials.id(desired),null).isEmpty()) return desired;
			if (!BuildPrintOptions.axe()) {
				ProjectionPlacement.hint(p,"用原木施工请开启 BuildPrint 的「使用斧头」");
				return null;
			}
			var base=ProjectionMaterials.sameAxis(desired,raw);
			if (base==null) return desired;
			if (!p.isAlive() || p.isUsingItem()) return null;
			if (axeSlot(p)>=0) return base;
		} catch (ReflectiveOperationException | LinkageError ignored) {}
		ProjectionPlacement.hint(p,"放置后需要去皮，请在可用槽位备好斧头");
		return null;
	}
	public static void pick(Minecraft mc,BlockState desired) {
		if (busy()) return;
		var base=material(mc,desired);
		if (base!=null) ProjectionPlacement.act(mc,null,base,true,false);
	}
	static void placed(Minecraft mc,BlockPos pos,BlockState raw,BlockState target) {
		pending=new Attempt(mc.level,mc.player,pos.immutable(),raw,target);
		confirmed=clicked=false;
		deadline=System.nanoTime()+TIMEOUT;
	}
	public static void verified(ClientLevel level,BlockPos pos,BlockState state) {
		var a=pending;
		if (a==null || a.level!=level || !a.pos.equals(pos)) return;
		if (state==a.target) clear();
		else if (state==a.raw) confirmed=true;
		else abort(a);
	}
	private static void abort(Attempt a) {
		clear();
		ProjectionPlacement.hint(a.player,"去皮未确认，请检查 "+a.pos.toShortString()+" 的原木");
	}
	private static boolean ready(Minecraft mc,Attempt a) {
		var p=a.player;
		return mc.level==a.level && mc.player==p && mc.gameMode!=null && BuildPrintOptions.axe()
			&& ProjectionMaterials.mapped(a.raw) && ProjectionMaterials.mapped(a.target)
			&& (mc.gui==null || mc.gui.screen()==null) && p.isAlive() && !p.isSpectator() && p.mayBuild() && !p.isUsingItem()
			&& p.inventoryMenu!=null && p.containerMenu==p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
			&& a.level.hasChunkAt(a.pos) && !a.level.isOutsideBuildHeight(a.pos)
			&& a.level.getWorldBorder().isWithinBounds(a.pos) && p.isWithinBlockInteractionRange(a.pos,0);
	}
	public static void tick(Minecraft mc) {
		var a=pending;
		if (a==null) return;
		var p=a.player;
		if (mc.level!=a.level || mc.player!=p) {clear();return;}
		if (System.nanoTime()>=deadline || !ready(mc,a)) {abort(a);return;}
		if (!confirmed || clicked || a.level.getBlockState(a.pos)!=a.raw) return;
		var center=Vec3.atCenterOf(a.pos);
		var face=Direction.getApproximateNearest(p.getEyePosition().subtract(center));
		var point=center.relative(face,0.5);
		if (p.getEyePosition().distanceToSqr(point)>p.blockInteractionRange()*p.blockInteractionRange()) return;
		var inv=p.getInventory();
		int prior=inv.getSelectedSlot();
		try {
			int slot=axeSlot(p);
			if (slot<0 || !p.mayUseItemAt(a.pos,face,inv.getItem(slot)) || !ProjectionPlacement.hold(mc,slot,true)
					|| !axe(p.getMainHandItem()) || !ready(mc,a) || a.level.getBlockState(a.pos)!=a.raw) {
				abort(a);
				return;
			}
			// PASS is common for Polymer. Neither a second raw update nor a
			// delayed final update may cause another swing on this cell.
			clicked=true;
			deadline=System.nanoTime()+TIMEOUT;
			ProjectionPlacement.expectStripped(a.pos,a.target);
			var hit=new BlockHitResult(point,face,a.pos,false);
			if (mc.gameMode.useItemOn(p,InteractionHand.MAIN_HAND,hit)==InteractionResult.FAIL) abort(a);
			else p.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT,true);
		} catch (ReflectiveOperationException | LinkageError e) {abort(a);}
		finally {
			if (mc.player==p && inv.getSelectedSlot()!=prior) inv.setSelectedSlot(prior);
		}
	}
}
