package com.orqol.compat.projection;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.orqol.OrQol;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.crafting.BrowserItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** A second, ordinary interaction after a verified projection placement. Never scan existing coral. */
public final class CoralCare {
	private CoralCare() {}
	public record Attempt(ClientLevel level, LocalPlayer player, BlockPos pos, BlockState wanted, boolean bp) {}
	private static Attempt pending;
	private static long deadline;
	private static boolean confirmed;
	private static boolean warned;

	public static void cancelBuildPrint() {
		if (pending!=null && pending.bp) pending=null;
	}
	public static void cancelLitematica() {
		if (pending!=null && !pending.bp) pending=null;
	}

	public static boolean applies(BlockState s) {
		return s!=null && (s.is(Blocks.BRAIN_CORAL_BLOCK) || s.is(Blocks.BUBBLE_CORAL_BLOCK)
			|| s.is(Blocks.FIRE_CORAL_BLOCK) || s.is(Blocks.HORN_CORAL_BLOCK) || s.is(Blocks.TUBE_CORAL_BLOCK))
			&& BrowserItems.active();
	}
	private static boolean dust(ItemStack stack) {
		if (!stack.is(Items.PAPER) || !"originrealms:dolomite_dust".equals(CustomBlockItemPredictor.polymerId(stack))) return false;
		var model=stack.get(DataComponents.CUSTOM_MODEL_DATA);
		return model!=null && Float.valueOf(6609f).equals(model.getFloat(0));
	}
	private static int find(Attempt a) throws ReflectiveOperationException {
		var inv=a.player.getInventory();
		for (int slot=0;slot<36;slot++)
			if (dust(inv.getItem(slot)) && ProjectionPlacement.usable(inv,slot,a.bp)) return slot;
		return -1;
	}
	private static boolean ready(Minecraft mc,Attempt a) {
		var p=a.player;
		return mc.level==a.level && mc.player==p && mc.gameMode!=null && BrowserItems.active()
			&& (a.bp ? BuildPrintOptions.coral() : LitematicaOptions.coral())
			&& (mc.gui==null || mc.gui.screen()==null) && !p.isSpectator() && p.mayBuild() && !p.isUsingItem()
			&& p.inventoryMenu!=null && p.containerMenu==p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
			&& a.level.hasChunkAt(a.pos) && !a.level.isOutsideBuildHeight(a.pos)
			&& a.level.getWorldBorder().isWithinBounds(a.pos) && p.isWithinBlockInteractionRange(a.pos,0);
	}
	// Only one coral may be awaiting confirmation, even if both projection hosts are installed.
	public static Attempt prepare(Minecraft mc,BlockPos pos,BlockState desired,boolean bp) {
		if (pending!=null || mc==null || mc.player==null || mc.level==null || pos==null || !applies(desired)) return null;
		var a=new Attempt(mc.level,mc.player,pos.immutable(),desired,bp);
		if (!ready(mc,a) || !a.level.getBlockState(pos).canBeReplaced()) return null;
		try {
			if (find(a)>=0) return a;
			ProjectionPlacement.hint(a.player,"缺少可用的白云石粉末，已暂停放置活珊瑚块");
		} catch (ReflectiveOperationException | LinkageError e) { incompatible(a,e); }
		return null;
	}
	// The host may abort before clicking, or translate PASS to SUCCESS and vice versa.
	// Observe only its first actual block use, before a last-in-stack placement consumes the item.
	public static InteractionResult place(Attempt a, MultiPlayerGameMode gm, LocalPlayer player,
			InteractionHand hand, BlockHitResult hit, Operation<InteractionResult> original) {
		if (a==null) return original.call(gm,player,hand,hit);
		if (pending!=null || player!=a.player || !player.getItemInHand(hand).is(a.wanted.getBlock().asItem())
				|| !a.level.getBlockState(a.pos).canBeReplaced()) return InteractionResult.FAIL;
		try {
			int slot=find(a);
			if (slot<0 || player.getCooldowns().isOnCooldown(player.getInventory().getItem(slot))) {
				ProjectionPlacement.hint(player,"白云石粉末暂不可用，已暂停放置活珊瑚块");
				return InteractionResult.FAIL;
			}
			if (!ProjectionPlacement.canHold(player,slot,a.bp)) {
				ProjectionPlacement.hint(player,"请给白云石粉末留一个可用的快捷栏位置");
				return InteractionResult.FAIL;
			}
		} catch (ReflectiveOperationException | LinkageError e) { incompatible(a,e);return InteractionResult.FAIL; }
		var result=original.call(gm,player,hand,hit);
		if (result!=InteractionResult.FAIL) {
			pending=a;
			confirmed=false;
			deadline=System.nanoTime()+2_000_000_000L;
		}
		return result;
	}
	public static void verified(ClientLevel level,BlockPos pos,BlockState state) {
		var a=pending;
		if (a==null || a.level!=level || !a.pos.equals(pos)) return;
		if (state==a.wanted) confirmed=true;
		else pending=null;
	}
	private static void incompatible(Attempt a,Throwable error) {
		pending=null;
		if (!warned) { warned=true;OrQol.LOGGER.warn("[ORQoL] coral placement host unavailable",error); }
		ProjectionPlacement.hint(a.player,"请手动给珊瑚块涂抹白云石粉末");
	}
	public static void tick(Minecraft mc) {
		var a=pending;
		if (a==null) return;
		if (!ready(mc,a)) {
			pending=null;
			if (mc.level==a.level && mc.player==a.player && BrowserItems.active())
				ProjectionPlacement.hint(a.player,"自动保湿已中断，请检查珊瑚块并手动补涂");
			return;
		}
		var p=a.player;
		if (System.nanoTime()>=deadline) {
			pending=null;
			ProjectionPlacement.hint(p,"珊瑚保湿超时，请检查并手动涂抹白云石粉末");
			return;
		}
		if (!confirmed) return;
		if (a.level.getBlockState(a.pos)!=a.wanted) { pending=null;return; }
		Vec3 center=Vec3.atCenterOf(a.pos);
		Direction face=Direction.getApproximateNearest(p.getEyePosition().subtract(center));
		Vec3 point=center.relative(face,0.5);
		if (p.getEyePosition().distanceToSqr(point)>p.blockInteractionRange()*p.blockInteractionRange()) return;
		var inv=p.getInventory();
		int prior=inv.getSelectedSlot();
		try {
			int slot=find(a);
			if (slot<0) {
				pending=null;
				ProjectionPlacement.hint(p,"白云石粉末不足，请手动给珊瑚保湿");
				return;
			}
			var stack=inv.getItem(slot);
			if (p.getCooldowns().isOnCooldown(stack) || !p.mayUseItemAt(a.pos,face,stack)) return;
			if (!ProjectionPlacement.hold(mc,slot,a.bp)) return;
			// Never retry a cancelled swap or a locally PASSing Polymer use.
			pending=null;
			try {
				if (!dust(p.getMainHandItem()) || !ready(mc,a) || a.level.getBlockState(a.pos)!=a.wanted) {
					ProjectionPlacement.hint(p,"切换粉末失败，请手动给珊瑚保湿");
					return;
				}
				var hit=new BlockHitResult(point,face,a.pos,false);
				var result=mc.gameMode.useItemOn(p,InteractionHand.MAIN_HAND,hit);
				if (result==InteractionResult.FAIL) ProjectionPlacement.hint(p,"涂抹失败，请手动给珊瑚保湿");
				else p.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT,true);
			} finally {
				if (mc.player==p && inv.getSelectedSlot()!=prior) inv.setSelectedSlot(prior);
			}
		} catch (ReflectiveOperationException | LinkageError e) { incompatible(a,e); }
	}
}
