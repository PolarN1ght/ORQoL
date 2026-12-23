package com.orqol.mixin;

import com.orqol.stash.ResourcePackOrder;
import java.util.Collection;
import java.util.List;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Restores the saved server-pack position after the selected pack list is rebuilt. */
@Mixin(PackRepository.class)
public abstract class PackRepositoryStashMixin {
	@Inject(method = "rebuildSelected", at = @At("RETURN"), cancellable = true, require = 1)
	private void orqol$restoreServerPackPosition(Collection<String> ids,
			CallbackInfoReturnable<List<Pack>> cir) {
		var reordered = ResourcePackOrder.reorder(cir.getReturnValue());
		if (reordered != cir.getReturnValue()) cir.setReturnValue(reordered);
	}
}
