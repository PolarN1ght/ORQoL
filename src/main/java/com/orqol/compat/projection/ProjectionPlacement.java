package com.orqol.compat.projection;

import com.orqol.OrQol;
import com.orqol.blocks.CustomBlockRules;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.compat.jade.ProjectionMaterials;
import com.orqol.config.OrqolConfig;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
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
	// Several hundred distinct server items can share a vanilla Item. The host
	// protects a slot from reuse, but selecting another hotbar slot bypasses it.
	private record Use(String id,int tick,long click) {}
	private static final Map<Item,Use> lastUse=new HashMap<>();
	private static java.lang.ref.WeakReference<LocalPlayer> lastPlayer=new java.lang.ref.WeakReference<>(null);
	private static int selectedAt=-1;
	public static void reset() {
		hostErrors.clear();
		lastUse.clear();
		selectedAt=-1;
		lastPlayer.clear();
		sent.clear();
		lastLevel.clear();
	}
	private static boolean waiting(LocalPlayer player,Item carrier,String id) throws ReflectiveOperationException {
		if (player.tickCount==selectedAt) return true;
		var previous=lastUse.get(carrier);
		if (previous==null || previous.id.equals(id)) return false;
		// Native acknowledgement tracking includes lag handling and a timeout.
		if (previous.tick==player.tickCount || !(boolean)BP.ANSWERED.invoke(null,player.level(),previous.click)) return true;
		lastUse.remove(carrier);
		return false;
	}
	static void expectStripped(BlockPos pos,BlockState target) {
		// Only deduplicate records here. ProjectionStrip handles axe responses,
		// which may repeat the original log before the stripped block arrives.
		sent.put(pos.asLong(),new Pending(target));
	}
	private static final class Pending {
		final long started=System.nanoTime();
		final long expiry=started+350_000_000L;
		final long observeUntil=started+3_000_000_000L;
		final BlockState desired;
		boolean observing;
		long click=-1;
		java.util.WeakHashMap<Object,Boolean> counted;
		Pending(BlockState desired) { this.desired=desired; }
	}
	// Observe only real server updates. Do not correct the world or issue another
	// click: a mismatch may be a delayed response or another player's placement.
	public static void verified(ClientLevel level,BlockPos pos,BlockState state) {
		if (sent.isEmpty() || lastLevel.get()!=level || state.isAir()) return;
		var pending=sent.get(pos.asLong());
		if (pending==null || !pending.observing
				|| System.nanoTime()>=pending.observeUntil) return;
		if (pending.desired==state) { pending.observing=false; return; }
		var expected=ProjectionMaterials.id(pending.desired);
		var actual=ProjectionMaterials.id(state);
		if (expected==null || actual==null) return;
		pending.observing=false;
		if (expected.equals(actual)) return;
		OrQol.LOGGER.warn("[ORQoL] BuildPrint material mismatch at {} expected={} received={} state={}",
			pos.toShortString(),expected,actual,state);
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
	private static final com.orqol.util.RetryGuard<Boolean> hostErrors = new com.orqol.util.RetryGuard<>(2);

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
		static final Method ANSWERED=method("com.buildprint.client.net.ClickAnswers","isAnswered",net.minecraft.world.level.Level.class,long.class);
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
		var desired=target.desired();
		var place=ProjectionStrip.material(mc,desired);
		if (place==null) return waitForMaterial();
		Result result=act(mc,target.pos(),place,true,true);
		if (result==Result.PLACED) {
			if (place!=desired) ProjectionStrip.placed(mc,target.pos(),place,desired);
			int slot=mc.player.getInventory().getSelectedSlot();
			own[slot]=ProjectionMaterials.stockId(mc.player.getMainHandItem());
			try {
				tick[slot]=(int)BP.CLOCK.invoke(null,mc.player);
				click[slot]=sent.get(target.pos().asLong()).click;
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
	static int find(LocalPlayer player,BlockState desired,boolean bp) throws ReflectiveOperationException {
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
		return support(mc,pos,desired,real,false,false);
	}
	static BlockHitResult support(Minecraft mc,BlockPos pos,BlockState desired,ItemStack real,boolean bp,boolean preview) {
		String id=ProjectionMaterials.id(desired);
		if (id==null || !(preview ? id.equals(ProjectionMaterials.stockId(real)) : ProjectionMaterials.matches(real,id))) return null;
		var level=mc.level;
		var player=mc.player;
		for (Direction face:FACES) {
			if (ProjectionMaterials.placementState(real,id,face)!=desired) continue;
			BlockPos base=pos.relative(face.getOpposite());
			if (level.isOutsideBuildHeight(base) || !level.hasChunkAt(base) || !level.getWorldBorder().isWithinBounds(base)
					|| !player.isWithinBlockInteractionRange(base,0)) continue;
			var surface=level.getBlockState(base);
			if (surface.isAir() || surface.canBeReplaced() || surface.hasBlockEntity()) continue;
			if (surface.is(Blocks.NOTE_BLOCK) && !CustomBlockRules.buildingSurface(surface)) continue;
			if (!surface.isFaceSturdy(level,base,face) &&
					!(surface.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock && ProjectionMaterials.mapped(surface))) continue;
			var hit=hit(player,pos,base,face,real);
			if (hit!=null) return hit;
		}
		// For oriented Origin blocks the face is an input to the model,
		// not a requirement for a matching neighbour. Try the empty cell
		// itself, using only faces that predict the exact blueprint state.
		if (bp && ProjectionMaterials.oriented(desired)
				&& level.hasChunkAt(pos) && !level.isOutsideBuildHeight(pos) && level.getWorldBorder().isWithinBounds(pos)
				&& player.isWithinBlockInteractionRange(pos,0) && level.getBlockState(pos).isAir()) {
			for (Direction face:FACES) {
				if (ProjectionMaterials.placementState(real,id,face)!=desired) continue;
				var hit=hit(player,pos,pos,face,real);
				if (hit!=null) return hit;
			}
		}
		return null;
	}
	private static BlockHitResult hit(LocalPlayer player,BlockPos pos,BlockPos base,Direction face,ItemStack real) {
		Vec3 point=Vec3.atCenterOf(base).relative(face,0.5);
		if (player.getEyePosition().distanceToSqr(point)>player.blockInteractionRange()*player.blockInteractionRange()) return null;
		var hit=new BlockHitResult(point,face,base,false);
		var context=new BlockPlaceContext(player,InteractionHand.MAIN_HAND,real,hit);
		return pos.equals(context.getClickedPos()) && context.canPlace() && player.mayUseItemAt(pos,face,real) ? hit : null;
	}
	private static String supportHint(BlockState desired,ItemStack stack,boolean bp) {
		String id=ProjectionMaterials.id(desired);
		if (bp && ProjectionMaterials.oriented(desired)) {
			for (Direction face:FACES) if (ProjectionMaterials.placementState(stack,id,face)==desired)
				return "请靠近"+ProjectionMaterials.label(desired)+"的目标位置";
			return "请调整人物朝向再放置"+ProjectionMaterials.label(desired);
		}
		return ProjectionMaterials.label(desired)+"需要与目标方向一致的支撑面";
	}

	public static Result act(Minecraft mc,BlockPos pos,BlockState desired,boolean bp,boolean place) {
		if (mc==null || mc.player==null || mc.gameMode==null || mc.level==null || mc.gui!=null && mc.gui.screen()!=null ||
				!ProjectionMaterials.mapped(desired)) return Result.NO_SPOT;
		LocalPlayer player=mc.player;
		if (player.isSpectator() || player.containerMenu!=player.inventoryMenu || player.inventoryMenu==null ||
				!player.inventoryMenu.getCarried().isEmpty()) return Result.NOT_YET;
		if (!place && !OrqolConfig.get().blockPicker) return Result.NO_SLOT;
		if (lastLevel.get()!=mc.level || lastPlayer.get()!=player) {
			reset();
			lastLevel=new java.lang.ref.WeakReference<>(mc.level);
			lastPlayer=new java.lang.ref.WeakReference<>(player);
		}
		if (hostErrors.blocked(bp)) return Result.NOT_YET;
		if (place) {
			if (!player.mayBuild() || mc.level.isOutsideBuildHeight(pos) || !mc.level.hasChunkAt(pos) ||
					!mc.level.getWorldBorder().isWithinBounds(pos) || !player.isWithinBlockInteractionRange(pos,0) ||
					!mc.level.getBlockState(pos).isAir() ||
					!mc.level.isUnobstructed(desired,pos,CollisionContext.placementContext(player))) return Result.NO_SPOT;
			long now=System.nanoTime();
			sent.values().removeIf(pending -> now>=pending.observeUntil);
			var prior=sent.get(pos.asLong());
			if (prior!=null && now<prior.expiry) return Result.NOT_YET;
		}
		try {
			int slot=find(player,desired,bp);
			if (slot<0) {
				if (bp && place && waiting(player,ProjectionMaterials.icon(desired).getItem(),ProjectionMaterials.id(desired)))
					return Result.NOT_YET;
				if (bp && place && BuildPrintPull.request(mc,desired)) return Result.NOT_YET;
				hint(player,"背包中缺少可用的"+ProjectionMaterials.label(desired));
				return Result.MISSING_ITEM;
			}
			ItemStack stack=player.getInventory().getItem(slot);
			var carrier=stack.getItem();
			String id=ProjectionMaterials.id(desired);
			if (bp && waiting(player,carrier,id)) return Result.NOT_YET;
			if (player.getCooldowns().isOnCooldown(stack)) return Result.NOT_YET;
			BlockHitResult hit=place ? support(mc,pos,desired,stack,bp,false) : null;
			if (place && hit==null) {
				hint(player,supportHint(desired,stack,bp));
				return Result.NO_SPOT;
			}
			boolean switching=bp && otherDesign(player.getMainHandItem(),carrier,id);
			if (!hold(mc,slot,bp)) return Result.NO_SLOT;
			ItemStack held=player.getMainHandItem();
			if (!ProjectionMaterials.matches(held,desired)) return Result.NOT_YET;
			// Give the selected slot one tick to sync. The next attempt resolves
			// the live target, stack, placement face and support again.
			// After a backpack swap the source holds the previous hotbar stack.
			if (switching || bp && !Inventory.isHotbarSlot(slot) && otherDesign(player.getInventory().getItem(slot),carrier,id)) {
				selectedAt=player.tickCount;
				return Result.NOT_YET;
			}
			if (!place) return Result.NOT_YET;
			// A delayed or cancelled inventory swap must never use the old item.
			if (ProjectionMaterials.placementState(held,CustomBlockItemPredictor.polymerId(held),hit.getDirection())!=desired ||
					!mc.level.getBlockState(pos).isAir()) return Result.NOT_YET;
			var pending=new Pending(bp ? desired : null);
			pending.observing=bp;
			sent.put(pos.asLong(),pending);
			int tick=player.tickCount;
			var result=mc.gameMode.useItemOn(player,InteractionHand.MAIN_HAND,hit);
			if (result==InteractionResult.FAIL) {
				sent.remove(pos.asLong());
				return Result.NO_SPOT;
			}
			// Polymer often returns PASS locally. Never send a second fallback useItem.
			if (bp) {
				pending.click=(long)BP.CLICK.invoke(null,mc.level);
				lastUse.put(carrier,new Use(id,tick,pending.click));
			} else LT.CACHE.invoke(null,pos.immutable());
			player.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT,true);
			hostErrors.success(bp);
			return Result.PLACED;
		} catch (ReflectiveOperationException | LinkageError ex) {
			if (hostErrors.fail(bp)) OrQol.LOGGER.warn("[ORQoL] incompatible projection host",ex);
			return Result.NOT_YET;
		}
	}
	private static boolean otherDesign(ItemStack stack,Item carrier,String wanted) {
		if (!stack.is(carrier)) return false;
		String id=ProjectionMaterials.stockId(stack);
		return id!=null && !wanted.equals(id);
	}
}
