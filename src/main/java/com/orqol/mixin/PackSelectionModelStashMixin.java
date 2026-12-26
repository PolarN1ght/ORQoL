package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.orqol.stash.ResourcePackOrder;
import java.util.List;
import net.minecraft.client.gui.screens.packs.PackSelectionModel;
import net.minecraft.server.packs.repository.Pack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PackSelectionModel.class)
public abstract class PackSelectionModelStashMixin {
    @Shadow @Final private List<Pack> selected;
    @Unique private List<ResourcePackOrder.Anchor> orqol$initialOrder;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void orqol$captureOrder(CallbackInfo ci) {
        orqol$initialOrder = ResourcePackOrder.snapshot(selected);
    }

    @WrapMethod(method = "updateRepoSelectedList")
    private void orqol$previewPacks(Operation<Void> original) {
        ResourcePackOrder.preview(() -> original.call());
    }

    @WrapMethod(method = "commit")
    private void orqol$commitPacks(Operation<Void> original) {
        ResourcePackOrder.commit(orqol$initialOrder, selected, () -> original.call());
        orqol$initialOrder = ResourcePackOrder.snapshot(selected);
    }
}
