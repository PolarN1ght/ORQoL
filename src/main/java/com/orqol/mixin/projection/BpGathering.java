package com.orqol.mixin.projection;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.orqol.compat.projection.BuildPrintGather;
import com.orqol.compat.projection.BuildPrintRecipes;
import com.orqol.compat.projection.BuildPrintRecipes.Gather;
import com.orqol.compat.projection.NearbyStock;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Pseudo @Mixin(targets="com.buildprint.schematic.compare.MaterialList",remap=false)
abstract class BpGatherBill implements BuildPrintRecipes.Bill {
	@Accessor("required") public abstract Map<String,Integer> orqol$required();
}

@Pseudo @Mixin(targets="com.buildprint.client.materials.Gathering",remap=false)
abstract class BpGathering {
	@Shadow private static String group;
	@Shadow private static long storedAt;

	@Inject(method={"start","stop"},at=@At("HEAD"))
	private static void orqol$reset(CallbackInfo ci) { BuildPrintGather.clear(); }

	// After the native 10-tick/hand-change throttle but before looking up a
	// same-named placement or group in the destination dimension.
	@Inject(method="tick",at=@At(value="INVOKE",target="Lcom/voxelsprout/common/world/CurrentWorld;key()Ljava/lang/String;"),cancellable=true)
	private static void orqol$away(Minecraft mc,CallbackInfo ci,@Local(ordinal=0) String key) {
		if (BuildPrintGather.changed(mc)) storedAt=0L;
		if (BuildPrintGather.refreshAway(mc,key,group!=null)) ci.cancel();
	}

	// feed() handles both a single placement and a group. Use the full in-scope
	// tally just like MaterialListScreen, even if all Origin rows are already built.
	@Unique private static Map<String,Integer> orqol$required=Map.of();

	@WrapOperation(method="feed",at=@At(value="INVOKE",
		target="Lcom/buildprint/schematic/compare/MaterialList;allEntries()Ljava/util/List;"))
	private static List<?> orqol$bill(@Coerce Object tally,Operation<List<?>> original) {
		orqol$required=((BuildPrintRecipes.Bill)tally).orqol$required();
		return original.call(tally);
	}

	@Inject(method="feed",at=@At("RETURN"))
	private static void orqol$release(@Coerce Object checks,@Coerce Object placement,CallbackInfo ci) {
		orqol$required=Map.of();
		BuildPrintGather.remember(checks,placement!=null || group!=null);
	}

	@ModifyArg(method="refreshStored",at=@At(value="INVOKE",
		target="Lcom/buildprint/schematic/compare/RawMaterials;along(Ljava/lang/String;Ljava/util/function/Function;)Ljava/util/Set;"),index=1)
	private static Function<String,Object> orqol$path(Function<String,Object> original) {
		return BuildPrintRecipes.select(orqol$required,original);
	}

	@ModifyArgs(method="feed",at=@At(value="INVOKE",
		target="Lcom/buildprint/client/materials/GatherList;update(Ljava/util/Map;Ljava/util/function/ToLongFunction;Ljava/util/function/ToLongFunction;Ljava/util/function/Function;ZLjava/util/function/Predicate;)Lcom/buildprint/client/materials/GatherList$Update;"))
	private static void orqol$gather(Args args) {
		if (!BuildPrintRecipes.active()) return;
		// BuildPrint reads the current tab and resets its rows on a view change.
		// Apply equivalent ingredient credit only in the raw materials view.
		boolean asBuilt=args.get(4);
		var nearby=NearbyStock.totals();
		if (!nearby.isEmpty()) args.set(2,(ToLongFunction<String>)id->nearby.getOrDefault(id,0));
		Function<String,Object> original=args.get(3);
		var lookup=BuildPrintRecipes.select(orqol$required,original);
		args.set(3,asBuilt ? lookup : new Gather(orqol$required,lookup));

		// Identify the hand once per refresh. Two unrelated blocks can use
		// exactly the same base item, as can their ordinary vanilla carrier.
		var player=Minecraft.getInstance().player;
		String held=player==null ? null : BuildPrintRecipes.stock(player.getMainHandItem());
		Predicate<String> nativeHand=args.get(5);
		Predicate<String> match=id -> held!=null ? !held.isEmpty() && held.equals(id)
			: BuildPrintRecipes.name(id)==null && nativeHand.test(id);
		args.set(5,match);
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.materials.GatherList",remap=false)
abstract class BpGatherList {
	@Unique private static final String UPDATE="update(Ljava/util/Map;Ljava/util/function/ToLongFunction;Ljava/util/function/ToLongFunction;Ljava/util/function/Function;ZLjava/util/function/Predicate;)Lcom/buildprint/client/materials/GatherList$Update;";

	@WrapOperation(method=UPDATE,at=@At(value="INVOKE",
		target="Lcom/buildprint/schematic/compare/RawMaterials;usage(Ljava/util/Map;Ljava/util/function/Function;)Ljava/util/Map;"))
	private Map<String,Long> orqol$usage(Map<String,Integer> owed,Function<String,Object> recipes,
			Operation<Map<String,Long>> original,@Local(argsOnly=true,ordinal=0) ToLongFunction<String> carried,
			@Local(argsOnly=true,ordinal=1) ToLongFunction<String> stored) {
		if (!(recipes instanceof Gather gather)) return original.call(owed,recipes);
		var usage=original.call(gather.required,recipes);
		gather.credit=BpRawCredit.orqol$covered(owed,recipes,carried,usage);
		gather.combined=BpRawCredit.orqol$covered(owed,recipes,id->carried.applyAsLong(id)+stored.applyAsLong(id),usage);
		return usage;
	}

	// Account for stored intermediates on the raw rows, just like the screen.
	// Otherwise GatherList adds separate "pick up finished item" rows and
	// subtracts their materials before the HUD denominator is computed.
	@ModifyArg(method=UPDATE,at=@At(value="INVOKE",
		target="Lcom/buildprint/schematic/compare/RawMaterials;breakdown(Ljava/util/Map;Ljava/util/function/Function;Ljava/util/function/ToLongFunction;Ljava/util/function/Consumer;Ljava/util/Map;Ljava/util/function/ObjLongConsumer;)Ljava/util/List;"),index=2)
	private ToLongFunction<String> orqol$loose(ToLongFunction<String> original,
			@Local(argsOnly=true) Function<String,Object> recipes,
			@Local(argsOnly=true,ordinal=0) ToLongFunction<String> carried) {
		return recipes instanceof Gather ? carried : original;
	}

	// GatherList already reduces demand before rounding each recipe batch.
	// Restore the equivalent credit on BOTH sides of its progress bar so that
	// the deficit remains unchanged and exactly matches the material screen.
	@ModifyArgs(method=UPDATE,at=@At(value="INVOKE",
		target="Lcom/buildprint/client/materials/GatherList$Row;<init>(Ljava/lang/String;JJJ)V"))
	private void orqol$credit(Args args,Map<String,Integer> owed,ToLongFunction<String> carried,
			ToLongFunction<String> stored,Function<String,Object> recipes,boolean built,Predicate<String> hand) {
		if (!(recipes instanceof Gather gather)) return;
		long made=gather.credit.getOrDefault(args.get(0),0L);
		long extra=gather.combined.getOrDefault(args.get(0),0L)-made;
		if (extra>0) args.set(2,(long)args.get(2)+extra);
		if (made<=0) return;
		args.set(1,(long)args.get(1)+made);
		args.set(3,(long)args.get(3)+made);
	}

	// held() normally checks the finished bill before the actual HUD rows.
	// Only hide it from that helper: a log uses its aggregate row and holding
	// a finished brick cannot append a separate brick or arbitrary dye row.
	@ModifyVariable(method="held",at=@At("HEAD"),argsOnly=true,ordinal=0)
	private static Map<String,? extends Number> orqol$hand(Map<String,? extends Number> owed,
			@Local(argsOnly=true) Function<String,Object> recipes) {
		return recipes instanceof Gather ? Map.of() : owed;
	}
}
