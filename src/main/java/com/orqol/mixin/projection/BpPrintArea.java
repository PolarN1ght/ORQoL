package com.orqol.mixin.projection;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.orqol.compat.projection.PrintArea;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo @Mixin(targets="com.buildprint.schematic.LoadedSchematic",remap=false)
abstract class BpPrintArea {
	@ModifyReturnValue(method="isVisible",at=@At("RETURN"))
	private boolean orqol$visible(boolean visible) { return visible && PrintArea.visible(this); }
	@ModifyReturnValue(method="viewVersion",at=@At("RETURN"))
	private int orqol$version(int version) { return version+PrintArea.revision(); }

	// The targeter, prerequisites, next-block walk and look HUD use this test.
	@ModifyReturnValue(method="layerShown",at=@At("RETURN"))
	private boolean orqol$shown(boolean shown,int x,int y,int z) {
		return shown && PrintArea.visible(this) && PrintArea.allows(x,y,z);
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.render.SchematicGhostSource",remap=false)
abstract class BpAreaSource {
	// Attach only to world meshes. File previews also construct GhostCells.
	@Inject(method="snapshot",at=@At("RETURN"))
	private void orqol$snapshot(int x,int y,int z,CallbackInfoReturnable<Object> cir) {
		if (cir.getReturnValue() instanceof PrintArea.Ghost ghost) ghost.orqol$area(PrintArea.snapshot());
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.assist.Printer",remap=false)
abstract class BpAreaPrinter {
	// Exclude cells before sorting and limiting the candidate list.
	@ModifyReturnValue(method="occupiesPlayer(Lnet/minecraft/world/phys/AABB;III)Z",at=@At("RETURN"))
	private static boolean orqol$skip(boolean occupied,AABB body,int x,int y,int z) {
		return occupied || !PrintArea.allows(x,y,z);
	}
	@ModifyReturnValue(method="inventorySignature",at=@At("RETURN"))
	private static long orqol$inventory(long value) { return value+PrintArea.revision(); }
	// Entity placement has no block material in the preparation map.
	@Inject(method="entities",at=@At("HEAD"),cancellable=true)
	private static void orqol$entities(CallbackInfoReturnable<Boolean> cir) {
		if (PrintArea.active()) cir.setReturnValue(false);
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.render.MissingOutlines",remap=false)
abstract class BpAreaOutlines {
	@Shadow @Final private static Map<?,?> BUILDS;
	@Unique private static int orqol$revision;
	@Inject(method="tick",at=@At("HEAD"))
	private static void orqol$refresh(CallbackInfo ci) {
		if (orqol$revision==PrintArea.revision()) return;
		orqol$revision=PrintArea.revision();
		BUILDS.clear();
	}
	// The host caches groups of four ints (world x,y,z and face bits).
	@ModifyReturnValue(method="cellsOf",at=@At("RETURN"))
	private static int[] orqol$cells(int[] cells) {
		if (!PrintArea.active()) return cells;
		int n=0;
		for (int i=0;i<cells.length;i+=4) if (PrintArea.allows(cells[i],cells[i+1],cells[i+2])) {
			if (i!=n) System.arraycopy(cells,i,cells,n,4);
			n+=4;
		}
		return n==cells.length?cells:java.util.Arrays.copyOf(cells,n);
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.render.StatusOverlay",remap=false)
abstract class BpAreaStatus {
	@Shadow private static long lastSignature;
	@Unique private static int orqol$revision;
	@Inject(method="tick",at=@At("HEAD"))
	private static void orqol$refresh(CallbackInfo ci) {
		if (orqol$revision==PrintArea.revision()) return;
		orqol$revision=PrintArea.revision();
		lastSignature=Long.MIN_VALUE;
	}
	@Inject(method="lambda$build$2",at=@At("HEAD"),cancellable=true)
	private static void orqol$marked(@Coerce Object scope,@Coerce Object placement,int px,int py,int pz,
			String dim,PriorityQueue<?> nearest,int cap,int x,int y,int z,@Coerce Object status,
			CallbackInfoReturnable<Boolean> cir) {
		if (!PrintArea.local(x,y,z)) cir.setReturnValue(true);
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.render.ExtraMarkerRenderer",remap=false)
abstract class BpAreaExtra {
	@ModifyReturnValue(method="boxes(Lcom/buildprint/schematic/LoadedSchematic;)Z",at=@At("RETURN"))
	private static boolean orqol$extras(boolean show) { return show && !PrintArea.active(); }
}

@Pseudo @Mixin(targets="com.buildprint.client.render.BuildStatusHud",remap=false)
abstract class BpAreaHud {
	@Unique private static final String LIST="Lcom/buildprint/schematic/compare/MaterialList;";
	@ModifyExpressionValue(method="render",at=@At(value="INVOKE",target="Lcom/buildprint/schematic/SchematicLibrary;displayName(Ljava/lang/String;)Ljava/lang/String;"))
	private static String orqol$title(String original) {
		var c=PrintArea.counts();
		return c==null?original:Component.translatable("orqol.print.progress",c.done(),c.total()).getString();
	}
	@ModifyExpressionValue(method="render",at=@At(value="INVOKE",target=LIST+"requiredTotal()J"))
	private static long orqol$total(long original) {
		var c=PrintArea.counts();
		return c==null?original:c.total();
	}
	@ModifyExpressionValue(method="render",at=@At(value="INVOKE",target=LIST+"placedTotal()J"))
	private static long orqol$placed(long original) {
		var c=PrintArea.counts();
		return c==null?original:c.done();
	}
	@ModifyExpressionValue(method="render",at=@At(value="INVOKE",target=LIST+"missing()J"))
	private static long orqol$incomplete(long original) {
		// Do not offer to hide a whole schematic on completing one area.
		return PrintArea.active()?1:original;
	}
	@Inject(method="summary",at=@At("HEAD"),cancellable=true)
	private static void orqol$summary(CallbackInfoReturnable<List<?>> cir) {
		var c=PrintArea.counts();
		if (c!=null) cir.setReturnValue(c.lines());
	}
	@Inject(method="heldFor",at=@At("HEAD"),cancellable=true)
	private static void orqol$held(CallbackInfoReturnable<Object> cir) {
		if (PrintArea.active()) cir.setReturnValue(null);
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.render.SchematicEntityRenderer",remap=false)
abstract class BpAreaEntities {
	@ModifyReturnValue(method="cellHidden",at=@At("RETURN"))
	private static boolean orqol$cell(boolean hidden,@Coerce Object loaded,@Coerce Object kinds,@Coerce Object diff,
			int x,int y,int z,boolean shelf) {
		return hidden || !PrintArea.local(x,y,z);
	}
	@Inject(method="submitEntity",at=@At("HEAD"),cancellable=true)
	private static void orqol$entity(CallbackInfo ci) { if (PrintArea.active()) ci.cancel(); }
}
