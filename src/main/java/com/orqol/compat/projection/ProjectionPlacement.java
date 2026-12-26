package com.orqol.compat.projection;

import com.orqol.OrQol;
import com.orqol.blocks.CustomBlockRules;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.compat.jade.JadeBlockNames;
import com.orqol.compat.jade.ProjectionMaterials;
import com.orqol.config.OrqolConfig;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Host owns targeting, input, slot protection and throttling. One invocation can issue at most one block use. */
public final class ProjectionPlacement {
	private ProjectionPlacement() {}
	public interface Target { BlockPos pos(); BlockState desired(); }
	public enum Result { PLACED, NOT_YET, NO_SPOT, NO_SLOT, MISSING_ITEM }
	private static final Direction[] FACES = {Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.EAST,Direction.WEST,Direction.DOWN};
	private static long lastHint;
	private static java.lang.ref.WeakReference<Object> lastLevel = new java.lang.ref.WeakReference<>(null);
	private static final Map<Long,Pending> sent = new HashMap<>();
	private static final class Pending {
		final long expiry=System.nanoTime()+350_000_000L;
		final BlockState desired;
		java.util.WeakHashMap<Object,Boolean> counted;
		Pending(BlockState desired) { this.desired=desired; }
	}
	// Client prediction and a server correction can both move one cell from
	// missing to correct. Only deduplicate our own click, per loaded projection.
	public static boolean duplicateRecord(Object loaded,BlockPos pos,BlockState state) {
		var pending=sent.get(pos.asLong());
		if (pending==null || pending.desired!=state || System.nanoTime()>=pending.expiry
				|| lastLevel.get()!=Minecraft.getInstance().level) return false;
		if (pending.counted==null) pending.counted=new java.util.WeakHashMap<>();
		return pending.counted.put(loaded,Boolean.TRUE)!=null;
	}
	private static boolean warned;

	private static Method method(String owner,String name,Class<?>... params) {
		try {
			var m = Class.forName(owner).getDeclaredMethod(name,params);
			m.setAccessible(true);
			return m;
		} catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
	}
	// Resolve host types only when using that host. Neither mod is a runtime requirement.
	private static final class BP {
		static final String SLOTS="com.buildprint.client.assist.HotbarSlots";
		static final Method USABLE=method(SLOTS,"usable",Inventory.class,int.class);
		static final Method HOLD=method(SLOTS,"hold",Minecraft.class,LocalPlayer.class,int.class);
		static final Method CLOCK=method("com.buildprint.client.assist.PlayerClock","now",net.minecraft.world.entity.player.Player.class);
		static final Method CLICK=method("com.buildprint.client.net.ClickAnswers","latest",net.minecraft.world.level.Level.class);
		static final Map<String,Object> RESULTS=new HashMap<>();
		static {
			try {
				for (Object value : Class.forName("com.buildprint.client.assist.PlaceExecutor$Result").getEnumConstants())
					RESULTS.put(((Enum<?>)value).name(),value);
			} catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
		}
	}
	private static final class LT {
		static final String SLOTS="fi.dy.masa.litematica.util.InventoryUtils";
		static final Method EMPTY=method(SLOTS,"getEmptyPickBlockableHotbarSlot",Inventory.class);
		static final Method TARGET=method(SLOTS,"getPickBlockTargetSlot",net.minecraft.world.entity.player.Player.class);
		static final Method SWAPPED=method("fi.dy.masa.litematica.util.EasyPlaceUtils","setEasyPlaceLastPickBlockTime");
		static final Method CACHE=method("fi.dy.masa.litematica.util.EasyPlaceUtils","cacheEasyPlacePosition",BlockPos.class);
	}
	public static Object waitForMaterial() { return BP.RESULTS.get("NOT_YET"); }
	public static Object buildPrint(Minecraft mc,Target target,String[] own,boolean[] used,int[] tick,long[] click) {
		Result result=act(mc,target.pos(),target.desired(),true,true);
		if (result==Result.PLACED) {
			int slot=mc.player.getInventory().getSelectedSlot();
			own[slot]=ProjectionMaterials.stockId(mc.player.getMainHandItem());
			try {
				tick[slot]=(int)BP.CLOCK.invoke(null,mc.player);
				click[slot]=(long)BP.CLICK.invoke(null,mc.level);
				used[slot]=true;
			} catch (ReflectiveOperationException e) { own[slot]=null; }
		}
		// BuildPrint's MISSING_ITEM tries to find a vanilla note block. Keep our specific hint.
		return BP.RESULTS.get(result==Result.MISSING_ITEM ? "NOT_YET" : result.name());
	}
	static void hint(LocalPlayer player,String message) {
		long now=System.nanoTime();
		if (lastHint==0 || now-lastHint>900_000_000L) {
			player.sendOverlayMessage(Component.literal(message));
			lastHint=now;
		}
	}
	private static int find(LocalPlayer player,BlockState desired,boolean bp) throws ReflectiveOperationException {
		Inventory inv=player.getInventory();
		for(int n=-1;n<36;n++) {
			int slot=n<0 ? inv.getSelectedSlot() : n;
			if (n>=0 && slot==inv.getSelectedSlot()) continue;
			if (!ProjectionMaterials.matches(inv.getItem(slot),desired)) continue;
			if (usable(inv,slot,bp)) return slot;
		}
		return -1;
	}
	static boolean usable(Inventory inv,int slot,boolean bp) throws ReflectiveOperationException {
		return !bp || (boolean)BP.USABLE.invoke(null,inv,slot);
	}
	// Resolve the extra checks only for backpack dust. Keep the existing block picker
	// independent, and don't advance Litematica's round-robin slot during a check.
	private static final class BpDestination {
		static final Method FOR_STACK=method(BP.SLOTS,"forStack",LocalPlayer.class,int.class);
	}
	private static final class LtDestination {
		static final Method ALLOWED=method(LT.SLOTS,"canPickToSlot",Inventory.class,int.class);
	}
	static boolean canHold(LocalPlayer player,int slot,boolean bp) throws ReflectiveOperationException {
		if (Inventory.isHotbarSlot(slot)) return true;
		if (bp) return Inventory.isHotbarSlot((int)BpDestination.FOR_STACK.invoke(null,player,slot));
		for (int i=0;i<9;i++)
			if ((boolean)LtDestination.ALLOWED.invoke(null,player.getInventory(),i)) return true;
		return false;
	}
	static boolean hold(Minecraft mc,int slot,boolean bp) throws ReflectiveOperationException {
		LocalPlayer player=mc.player;
		var inv=player.getInventory();
		if (inv.getSelectedSlot()==slot) return true;
		if (bp) return (int)BP.HOLD.invoke(null,mc,player,slot)>=0;
		if (slot<9) { inv.setSelectedSlot(slot); return true; }
		// Litematica chooses the destination. MaLiLib's default lookup ignores components,
		// so swap the verified source slot directly, even if a different stack uses the same paper.
		int dest=(int)LT.EMPTY.invoke(null,inv);
		if (dest<0) dest=(int)LT.TARGET.invoke(null,player);
		if (!Inventory.isHotbarSlot(dest)) return false;
		mc.gameMode.handleContainerInput(player.inventoryMenu.containerId,slot,dest,
			net.minecraft.world.inventory.ContainerInput.SWAP,player);
		inv.setSelectedSlot(dest);
		LT.SWAPPED.invoke(null);
		return true;
	}
	public static BlockHitResult support(Minecraft mc,BlockPos pos,BlockState desired,ItemStack real) {
		String id=CustomBlockItemPredictor.polymerId(real);
		if (id==null || !ProjectionMaterials.matches(real,desired)) return null;
		var level=mc.level;
		var player=mc.player;
		for (Direction face:FACES) {
			if (JadeBlockNames.placementState(real,id,face)!=desired) continue;
			BlockPos base=pos.relative(face.getOpposite());
			if (level.isOutsideBuildHeight(base) || !level.hasChunkAt(base) || !level.getWorldBorder().isWithinBounds(base)
					|| !player.isWithinBlockInteractionRange(base,0)) continue;
			var surface=level.getBlockState(base);
			if (surface.isAir() || surface.canBeReplaced() || surface.hasBlockEntity()) continue;
			if (surface.is(Blocks.NOTE_BLOCK) && !CustomBlockRules.buildingSurface(surface)) continue;
			if (!surface.isFaceSturdy(level,base,face)) continue;
			Vec3 point=Vec3.atCenterOf(base).relative(face,0.5);
			if (player.getEyePosition().distanceToSqr(point)>player.blockInteractionRange()*player.blockInteractionRange()) continue;
			BlockHitResult hit=new BlockHitResult(point,face,base,false);
			var context=new BlockPlaceContext(player,InteractionHand.MAIN_HAND,real,hit);
			if (pos.equals(context.getClickedPos()) && context.canPlace() && player.mayUseItemAt(pos,face,real)) return hit;
		}
		return null;
	}

	public static Result act(Minecraft mc,BlockPos pos,BlockState desired,boolean bp,boolean place) {
		if (mc==null || mc.player==null || mc.gameMode==null || mc.level==null || mc.gui!=null && mc.gui.screen()!=null ||
				!ProjectionMaterials.mapped(desired)) return Result.NO_SPOT;
		LocalPlayer player=mc.player;
		if (player.isSpectator() || player.containerMenu!=player.inventoryMenu || player.inventoryMenu==null ||
				!player.inventoryMenu.getCarried().isEmpty()) return Result.NOT_YET;
		if (!place && !OrqolConfig.get().blockPicker) return Result.NO_SLOT;
		if (place) {
			if (!player.mayBuild() || mc.level.isOutsideBuildHeight(pos) || !mc.level.hasChunkAt(pos) ||
					!mc.level.getWorldBorder().isWithinBounds(pos) || !player.isWithinBlockInteractionRange(pos,0) ||
					!mc.level.getBlockState(pos).isAir() ||
					!mc.level.isUnobstructed(desired,pos,CollisionContext.placementContext(player))) return Result.NO_SPOT;
			if (lastLevel.get()!=mc.level) { sent.clear(); lastLevel=new java.lang.ref.WeakReference<>(mc.level); }
			long now=System.nanoTime();
			sent.values().removeIf(pending -> now>=pending.expiry);
			if (sent.containsKey(pos.asLong())) return Result.NOT_YET;
		}
		try {
			int slot=find(player,desired,bp);
			if (slot<0) {
				hint(player,"背包中缺少可用的"+ProjectionMaterials.label(desired));
				return Result.MISSING_ITEM;
			}
			ItemStack stack=player.getInventory().getItem(slot);
			if (player.getCooldowns().isOnCooldown(stack)) return Result.NOT_YET;
			BlockHitResult hit=place ? support(mc,pos,desired,stack) : null;
			if (place && hit==null) {
				hint(player,ProjectionMaterials.label(desired)+"需要与目标方向一致的支撑面");
				return Result.NO_SPOT;
			}
			if (!hold(mc,slot,bp)) return Result.NO_SLOT;
			ItemStack held=player.getMainHandItem();
			if (!ProjectionMaterials.matches(held,desired)) return Result.NOT_YET;
			if (!place) return Result.NOT_YET;
			// A delayed or cancelled inventory swap must never use the old item.
			if (JadeBlockNames.placementState(held,CustomBlockItemPredictor.polymerId(held),hit.getDirection())!=desired ||
					!mc.level.getBlockState(pos).isAir()) return Result.NOT_YET;
			sent.put(pos.asLong(),new Pending(bp ? desired : null));
			var result=mc.gameMode.useItemOn(player,InteractionHand.MAIN_HAND,hit);
			if (result==InteractionResult.FAIL) {
				sent.remove(pos.asLong());
				return Result.NO_SPOT;
			}
			// Polymer often returns PASS locally. Never send a second fallback useItem.
			if (!bp) LT.CACHE.invoke(null,pos.immutable());
			player.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT,true);
			return Result.PLACED;
		} catch (ReflectiveOperationException | LinkageError ex) {
			if (!warned) { warned=true; OrQol.LOGGER.warn("[ORQoL] incompatible projection host",ex); }
			return Result.NOT_YET;
		}
	}
}
