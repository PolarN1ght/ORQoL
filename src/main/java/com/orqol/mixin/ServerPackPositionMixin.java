package com.orqol.mixin;

import com.orqol.stash.ResourcePackOrder;
import net.minecraft.server.packs.repository.Pack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only the position is editable. Required packs stay required. */
@Mixin(Pack.class)
public abstract class ServerPackPositionMixin {
    @Inject(method = "isFixedPosition", at = @At("RETURN"), cancellable = true)
    private void orqol$allowReordering(CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && ResourcePackOrder.managed((Pack)(Object)this)) cir.setReturnValue(false);
    }
}
