package com.orqol.mixin.projection;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.orqol.compat.projection.CoralCare;
import com.orqol.compat.projection.LitematicaOptions;
import com.orqol.compat.projection.LitematicaRecipes;
import com.google.common.collect.ImmutableList;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import com.orqol.compat.jade.ProjectionMaterials;
import com.orqol.compat.projection.ProjectionPlacement;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Pseudo @Mixin(targets="fi.dy.masa.litematica.config.Configs$Generic",remap=false)
abstract class LtOptions {
	@Shadow @Final @Mutable public static ImmutableList<?> OPTIONS;
	@Inject(method="<clinit>",at=@At("RETURN"))
	private static void orqol$options(CallbackInfo ci) {
		OPTIONS=LitematicaOptions.extend(OPTIONS);
	}
}

@Pseudo @Mixin(targets="fi.dy.masa.litematica.render.OverlayRenderer",remap=false)
abstract class LtBlockInfo {
	@Shadow @Final private java.util.List<String> blockInfoLines;
	@Inject(method="addBlockInfoLines",at=@At("HEAD"),cancellable=true)
	private void orqol$blockInfo(BlockState state,CallbackInfo ci) {
		if (LitematicaOptions.blocks() && ProjectionMaterials.appendBlockInfo(state,blockInfoLines)) ci.cancel();
	}
}

@Pseudo @Mixin(targets="fi.dy.masa.litematica.materials.MaterialCache",remap=false)
abstract class LtCache {
	@Inject(method={"getRequiredBuildItemForState(Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/item/ItemStack;",
		"getItemForDisplayNameForState"},at=@At("HEAD"),cancellable=true,require=2)
	private void orqol$item(BlockState state,CallbackInfoReturnable<ItemStack> cir) {
		if (!LitematicaOptions.blocks()) return;
		var stack=ProjectionMaterials.icon(state);
		if (!stack.isEmpty()) cir.setReturnValue(stack);
	}
	@Inject(method="getRequiredBuildItemForState(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/item/ItemStack;",
		at=@At("HEAD"),cancellable=true)
	private void orqol$located(BlockState state,Level world,BlockPos pos,CallbackInfoReturnable<ItemStack> cir) { orqol$item(state,cir); }
}

// Only normalize keys made by Litematica. Leave MaLiLib's global equality and the user's stacks unchanged.
@Pseudo @Mixin(targets="fi.dy.masa.litematica.materials.MaterialListUtils",remap=false)
abstract class LtCounts {
	@ModifyArgs(method={"convertStatesToStacks","getInventoryItemCounts","getStoredItemCounts","getBundleItemCounts","updateAvailableCounts"},
		at=@At(value="INVOKE",target="Lfi/dy/masa/malilib/util/data/ItemType;<init>(Lnet/minecraft/world/item/ItemStack;ZZ)V"))
	private static void orqol$key(Args args) {
		ItemStack stack=args.get(0);
		if (!LitematicaOptions.blocks() || !LitematicaRecipes.compare(stack)) return;
		ItemStack key=LitematicaRecipes.key(stack);
		if (!key.isEmpty()) args.set(0,key);
		args.set(2,true);
	}
}
@Pseudo @Mixin(targets="fi.dy.masa.litematica.materials.MaterialListEntry",remap=false)
abstract class LtEntry implements LitematicaRecipes.Entry {
	@ModifyArgs(method="<init>",at=@At(value="INVOKE",target="Lfi/dy/masa/malilib/util/data/ItemType;<init>(Lnet/minecraft/world/item/ItemStack;ZZ)V"))
	private void orqol$distinct(Args args) {
		if (LitematicaOptions.blocks() && LitematicaRecipes.compare(args.get(0))) args.set(2,true);
	}
}

@Pseudo @Mixin(targets="fi.dy.masa.litematica.util.InventoryUtils",remap=false)
abstract class LtPick {
	@Inject(method="schematicWorldPickBlock",at=@At("HEAD"),cancellable=true)
	private static void orqol$pick(ItemStack stack,BlockPos pos,Level schematic,Minecraft mc,CallbackInfo ci) {
		if (!LitematicaOptions.blocks() || !ProjectionMaterials.synthetic(stack)) return;
		ci.cancel();
		if (schematic!=null) ProjectionPlacement.act(mc,pos,schematic.getBlockState(pos),false,false);
	}
}

// At this point the host has checked the configured easy-place mode, range, replaceability and its cooldown.
@Pseudo @Mixin(targets={"fi.dy.masa.litematica.util.WorldUtils","fi.dy.masa.litematica.util.EasyPlaceUtils"},remap=false)
abstract class LtPlace {
	@Inject(method={"doEasyPlaceAction","handleEasyPlace()Lnet/minecraft/world/InteractionResult;"},
		at=@At(value="INVOKE",target="Lfi/dy/masa/litematica/util/InventoryUtils;schematicWorldPickBlock(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/Level;Lnet/minecraft/client/Minecraft;)V"),cancellable=true)
	private static void orqol$easy(CallbackInfoReturnable<InteractionResult> cir,@Local(ordinal=0) BlockState desired,@Local(ordinal=0) BlockPos pos,
			@Share("coral") LocalRef<CoralCare.Attempt> coral) {
		if (CoralCare.applies(desired) && LitematicaOptions.coral()) {
			coral.set(CoralCare.prepare(Minecraft.getInstance(),pos,desired,false));
			if (coral.get()==null) cir.setReturnValue(InteractionResult.FAIL);
			return;
		}
		if (!LitematicaOptions.blocks()) return;
		if (ProjectionMaterials.previewOnly(desired)) {
			cir.setReturnValue(InteractionResult.FAIL);
			return;
		}
		if (!ProjectionMaterials.mapped(desired)) return;
		var result=ProjectionPlacement.act(Minecraft.getInstance(),pos,desired,false,true);
		cir.setReturnValue(result==ProjectionPlacement.Result.PLACED ? InteractionResult.SUCCESS : InteractionResult.FAIL);
	}
	@WrapOperation(method={"doEasyPlaceAction","handleEasyPlace()Lnet/minecraft/world/InteractionResult;"},
		at=@At(value="INVOKE",ordinal=0,target="Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
	private static InteractionResult orqol$coral(MultiPlayerGameMode gm,LocalPlayer p,InteractionHand hand,BlockHitResult hit,
			Operation<InteractionResult> original,@Share("coral") LocalRef<CoralCare.Attempt> coral) {
		return CoralCare.place(coral.get(),gm,p,hand,hit,original);
	}
}

@Pseudo @Mixin(targets={"fi.dy.masa.litematica.util.SchematicPlacingUtils","fi.dy.masa.litematica.util.WorldPlacingUtils",
	"fi.dy.masa.litematica.util.SchematicUtils"},remap=false)
abstract class LtTurn {
	@WrapOperation(method={"placeBlocksWithinChunk","placeBlocksToProtoChunk","getUntransformedBlockState"},
		at=@At(value="INVOKE",target="Lnet/minecraft/world/level/block/state/BlockState;rotate(Lnet/minecraft/world/level/block/Rotation;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private static BlockState orqol$turn(BlockState state,Rotation turn,Operation<BlockState> original) {
		var result=original.call(state,turn);
		return LitematicaOptions.blocks() ? ProjectionMaterials.rotate(result,turn) : result;
	}
	@WrapOperation(method={"placeBlocksWithinChunk","placeBlocksToProtoChunk","getUntransformedBlockState"},
		at=@At(value="INVOKE",target="Lnet/minecraft/world/level/block/state/BlockState;mirror(Lnet/minecraft/world/level/block/Mirror;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private static BlockState orqol$mirror(BlockState state,Mirror turn,Operation<BlockState> original) {
		var result=original.call(state,turn);
		return LitematicaOptions.blocks() ? ProjectionMaterials.mirror(result,turn) : result;
	}
}
@Pseudo @Mixin(targets="fi.dy.masa.litematica.schematic.LitematicaSchematic",remap=false)
abstract class LtWorld {
	@WrapOperation(method="placeBlocksToWorld",
		at=@At(value="INVOKE",target="Lnet/minecraft/world/level/block/state/BlockState;rotate(Lnet/minecraft/world/level/block/Rotation;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState orqol$turn(BlockState state,Rotation turn,Operation<BlockState> original) {
		var result=original.call(state,turn);
		return LitematicaOptions.blocks() ? ProjectionMaterials.rotate(result,turn) : result;
	}
	@WrapOperation(method="placeBlocksToWorld",
		at=@At(value="INVOKE",target="Lnet/minecraft/world/level/block/state/BlockState;mirror(Lnet/minecraft/world/level/block/Mirror;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState orqol$mirror(BlockState state,Mirror turn,Operation<BlockState> original) {
		var result=original.call(state,turn);
		return LitematicaOptions.blocks() ? ProjectionMaterials.mirror(result,turn) : result;
	}
}

// Only bridge a direct level change. Login/logout and an inactive HUD retain
// native behaviour. Never carry placements or renderer registrations across.
@Pseudo @Mixin(targets="fi.dy.masa.litematica.event.WorldLoadListener",remap=false)
abstract class LtGathering {
	@WrapOperation(method="onWorldLoadPost",at=@At(value="INVOKE",target="Lfi/dy/masa/litematica/data/DataManager;load()V"))
	private void orqol$load(Operation<Void> original,@Local(argsOnly=true,ordinal=0) ClientLevel before,
			@Local(argsOnly=true,ordinal=1) ClientLevel after) {
		Object active=null;
		if (before!=null && after!=null && before.dimension()!=after.dimension()
				&& ((LtSession)before).orqol$connection()!=null
				&& ((LtSession)before).orqol$connection()==((LtSession)after).orqol$connection()) {
			active=LitematicaRecipes.activeHud();
		}
		original.call();
		if (active!=null) LitematicaRecipes.restoreHud(active);
	}
}
