package com.orqol.mixin.projection;

import java.util.Map;
import java.util.function.Function;
import java.util.function.ToLongFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo @Mixin(targets="com.buildprint.schematic.compare.RawMaterials",remap=false)
public interface BpRawCredit {
	@Invoker("coveredByMade")
	static Map<String,Long> orqol$covered(Map<String,Integer> owed,Function<String,Object> recipes,
			ToLongFunction<String> stock,Map<String,Long> usage) {
		throw new AssertionError();
	}
}
