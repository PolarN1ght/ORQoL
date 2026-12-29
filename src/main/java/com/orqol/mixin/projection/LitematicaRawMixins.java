package com.orqol.mixin.projection;

import com.google.common.collect.ImmutableList;
import com.google.gson.JsonElement;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.orqol.OrQol;
import com.orqol.compat.projection.LitematicaRecipes;
import com.orqol.compat.projection.LitematicaRecipes.Report;
import java.util.List;
import java.util.Set;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Pseudo @Mixin(targets="fi.dy.masa.litematica.materials.MaterialListBase",remap=false)
abstract class LtBill implements LitematicaRecipes.Bill {
	@Accessor("ignored") public abstract Set<?> orqol$ignored();
}

// Keep the host's button, output paths, optional details, errors and file writes.
// Only take over rows with audited recipes in a list containing Origin blocks.
@Pseudo @Mixin(targets="fi.dy.masa.litematica.materials.json.MaterialListJson",remap=false)
abstract class LtJson {
	@Unique private Report orqol$report;
	@Shadow @Final private List<?> data;

	@Inject(method="readMaterialListAll",at=@At("HEAD"),cancellable=true)
	private void orqol$all(@Coerce Object list,@Coerce Object cache,boolean craftingOnly,CallbackInfoReturnable<Boolean> cir) {
		orqol$prepare(list,cache,false,cir);
	}

	@Inject(method="readMaterialListMissingOnly",at=@At("HEAD"),cancellable=true)
	private void orqol$missing(@Coerce Object list,@Coerce Object cache,boolean craftingOnly,CallbackInfoReturnable<Boolean> cir) {
		orqol$prepare(list,cache,true,cir);
	}

	@Unique private void orqol$prepare(Object list,Object cache,boolean missing,CallbackInfoReturnable<Boolean> cir) {
		orqol$report=null;
		((LitematicaRecipes.Cache)cache).orqol$report(null);
		try {
			orqol$report=LitematicaRecipes.prepare((LitematicaRecipes.Bill)list,missing);
			if (orqol$report!=null) data.clear();
		} catch (RuntimeException | LinkageError ex) {
			OrQol.LOGGER.warn("[ORQoL] Could not export Origin raw materials",ex);
			cir.setReturnValue(false);
		}
	}

	@ModifyExpressionValue(method="readMaterialListAll",at=@At(value="INVOKE",
		target="Lfi/dy/masa/litematica/materials/MaterialListBase;getMaterialsAll()Lcom/google/common/collect/ImmutableList;"))
	private ImmutableList<?> orqol$vanilla(ImmutableList<?> entries) {
		return orqol$report==null ? entries : orqol$report.remaining(entries);
	}

	@ModifyExpressionValue(method="readMaterialListMissingOnly",at=@At(value="INVOKE",
		target="Lfi/dy/masa/litematica/materials/MaterialListBase;getMaterialsMissingOnly(Z)Ljava/util/List;"))
	private List<?> orqol$vanillaMissing(List<?> entries) {
		return orqol$report==null ? entries : orqol$report.remaining(entries);
	}

	// Litematica returns false when no vanilla rows remain. An empty shortage
	// is a valid report too, and must not leave the previous shopping list on disk.
	@Inject(method={"readMaterialListAll","readMaterialListMissingOnly"},at=@At("RETURN"),cancellable=true)
	private void orqol$attach(@Coerce Object list,@Coerce Object cache,boolean craftingOnly,CallbackInfoReturnable<Boolean> cir) {
		if (orqol$report!=null) {
			((LitematicaRecipes.Cache)cache).orqol$report(orqol$report);
			cir.setReturnValue(true);
		}
	}

	@ModifyExpressionValue(method="writeRecipeDetailJson",at=@At(value="INVOKE",target="Ljava/util/List;isEmpty()Z"))
	private boolean orqol$empty(boolean empty) { return empty && orqol$report==null; }

	@ModifyReturnValue(method="toJson",at=@At("RETURN"))
	private JsonElement orqol$details(JsonElement json) {
		return orqol$report==null ? json : orqol$report.details(json);
	}

	@Inject(method="clear",at=@At("HEAD"))
	private void orqol$reset(CallbackInfo ci) { orqol$report=null; }
}

@Pseudo @Mixin(targets="fi.dy.masa.litematica.materials.json.MaterialListJsonCache",remap=false)
abstract class LtJsonCache implements LitematicaRecipes.Cache {
	@Unique private Report orqol$report;
	public void orqol$report(Report report) { orqol$report=report; }

	@ModifyReturnValue(method={"isEmptyFlat","isEmptyCombined"},at=@At("RETURN"))
	private boolean orqol$empty(boolean empty) { return empty && orqol$report==null; }

	@ModifyReturnValue(method="toFlatJson",at=@At("RETURN"))
	private JsonElement orqol$steps(JsonElement json) {
		return orqol$report==null ? json : orqol$report.raw(json,false);
	}

	@ModifyReturnValue(method="toCombinedJson",at=@At("RETURN"))
	private JsonElement orqol$simplified(JsonElement json) {
		return orqol$report==null ? json : orqol$report.raw(json,true);
	}

	@Inject(method="clearAll",at=@At("HEAD"))
	private void orqol$reset(CallbackInfo ci) { orqol$report=null; }
}
