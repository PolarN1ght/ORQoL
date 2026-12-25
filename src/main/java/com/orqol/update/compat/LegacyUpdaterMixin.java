package com.orqol.update.compat;

import com.orqol.update.LegacyBridge;
import net.fabricmc.loader.api.FabricLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets="plus.UpdateClient", remap=false)
abstract class LegacyUpdaterMixin implements LegacyBridge {
    @Inject(method="onInitializeClient()V", at=@At("HEAD"), cancellable=true, require=1, remap=false)
    private void orqol$useBuiltin(CallbackInfo ci) {
        if (FabricLoader.getInstance().isModLoaded("originrealmsplus_updates")) {
            ci.cancel();
            System.out.println("[ORPlus Update] Legacy pack updater skipped");
        }
    }
}
