package com.orqol.mixin.projection;

import com.orqol.compat.projection.BuildPrintRecipes;
import com.orqol.compat.projection.NearbyStock;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo @Mixin(targets="com.buildprint.client.gui.MaterialListScreen",remap=false)
abstract class BpMaterialsScreen implements BuildPrintRecipes.View {
	@Shadow private Path filePath;
	@Shadow @Final private boolean withProgress;
	@Shadow private boolean reading;
	@Shadow private boolean hasAnyRows;
	@Shadow private int tickCounter;
	@Shadow private Map<String,Integer> stored;
	@Shadow private boolean storedShown;
	@Shadow private long storedCheckedAt;
	@Shadow private boolean locateShown;
	@Shadow @Final private Map<String,?> sortedInto;
	@Shadow private void rebuildRows() { throw new AssertionError(); }

	@Inject(method="refreshStored",at=@At("RETURN"))
	private void orqol$nearby(CallbackInfo ci) {
		if (!withProgress || !BuildPrintRecipes.active()) return;
		var counts=NearbyStock.totals();
		if (counts.isEmpty()) return;
		// Sorted has no position keys in countAll, so never sum overlapping indexes.
		stored=counts;
		storedShown=true;
		locateShown=false;
		storedCheckedAt=0L;
	}

	@Inject(method="footerLeft",at=@At("RETURN"))
	private void orqol$areaButton(CallbackInfoReturnable<List<Object>> cir) {
		if (withProgress && !cir.getReturnValue().isEmpty() && BuildPrintRecipes.active()) {
			com.orqol.compat.projection.PrintPicker.addButton(this,cir.getReturnValue());
		}
	}

	// forFile normally suppresses InventoryTally altogether. Enable its native
	// held, packed and missing columns without creating a placement or world diff.
	@ModifyArg(method="forFile",at=@At(value="INVOKE",target="Lcom/buildprint/client/gui/MaterialListScreen;<init>(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;ZLcom/buildprint/schematic/LoadedSchematic;Ljava/lang/String;)V"),index=2)
	private static boolean orqol$fileInventory(boolean progress) {
		return progress || (Minecraft.getInstance().player!=null && BuildPrintRecipes.active());
	}
	@Redirect(method="titleBeside",at=@At(value="FIELD",target="Lcom/buildprint/client/gui/MaterialListScreen;withProgress:Z"))
	private boolean orqol$fileTitle(@Coerce Object screen) {
		return filePath==null && withProgress;
	}
	@Inject(method="tick",at=@At("TAIL"))
	private void orqol$refreshFile(CallbackInfo ci) {
		if (filePath!=null && withProgress && !reading && hasAnyRows && ++tickCounter%10==0) {
			sortedInto.clear();
			rebuildRows();
		}
	}

	// Select once from the complete bill, not the owed subset. All custom blocks
	// may already be placed, yet the raw totals must still use the same graph.
	@Unique private Function<String,Object> orqol$recipes;
	@Unique private static final String RAW="Lcom/buildprint/schematic/compare/RawMaterials;";
	@ModifyArg(method="items",at=@At(value="INVOKE",target=RAW+"usage(Ljava/util/Map;Ljava/util/function/Function;)Ljava/util/Map;"),index=1)
	private Function<String,Object> orqol$usage(Map<String,Integer> required,Function<String,Object> original) {
		orqol$recipes=BuildPrintRecipes.select(required,original);
		return orqol$recipes;
	}
	public Function<String,Object> orqol$lookup(Function<String,Object> original) {
		return orqol$recipes==null ? original : orqol$recipes;
	}
	@ModifyArg(method="items",at=@At(value="INVOKE",target=RAW+"lines(Ljava/util/Map;Ljava/util/Map;Ljava/util/Map;Ljava/util/function/Function;)Ljava/util/List;"),index=3)
	private Function<String,Object> orqol$totals(Function<String,Object> f) { return orqol$lookup(f); }
	@ModifyArg(method="credit",at=@At(value="INVOKE",target=RAW+"coveredByMade(Ljava/util/Map;Ljava/util/function/Function;Ljava/util/function/ToLongFunction;Ljava/util/Map;)Ljava/util/Map;"),index=1,require=2)
	private Function<String,Object> orqol$credit(Function<String,Object> f) { return orqol$lookup(f); }
	@ModifyArg(method={"refreshStored","locateId"},at=@At(value="INVOKE",target=RAW+"along(Ljava/lang/String;Ljava/util/function/Function;)Ljava/util/Set;"),index=1,require=3)
	private Function<String,Object> orqol$path(Function<String,Object> f) { return orqol$lookup(f); }
	@ModifyArg(method="ratioText",at=@At(value="INVOKE",target=RAW+"chain(Ljava/lang/String;Ljava/lang/String;Ljava/util/function/Function;)Lcom/buildprint/schematic/compare/RawMaterials$Chain;"),index=2)
	private static Function<String,Object> orqol$ratio(Function<String,Object> f) {
		var gui=Minecraft.getInstance().gui;
		return gui!=null && gui.screen() instanceof BuildPrintRecipes.View view ? view.orqol$lookup(f) : f;
	}
}
