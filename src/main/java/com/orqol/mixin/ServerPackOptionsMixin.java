package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.orqol.stash.ResourcePackOrder;
import net.minecraft.client.Options;
import net.minecraft.server.packs.repository.Pack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Options.class)
public abstract class ServerPackOptionsMixin {
    // A downloaded pack is session-only. Keep its volatile ID out of options.txt.
    @WrapOperation(method = "updateResourcePacks", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/packs/repository/Pack;isFixedPosition()Z"))
    private boolean orqol$skipTransientPack(Pack pack, Operation<Boolean> original) {
        return ResourcePackOrder.managed(pack) || original.call(pack);
    }

    // If only the server pack moved, the persistent local list is unchanged. Reload once anyway.
    @ModifyExpressionValue(method = "updateResourcePacks", at = @At(value = "INVOKE",
            target = "Ljava/util/List;equals(Ljava/lang/Object;)Z"))
    private boolean orqol$includeServerOrder(boolean same) {
        return same && !ResourcePackOrder.changed();
    }
}
