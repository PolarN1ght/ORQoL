package com.orqol.mixin;

import com.orqol.lang.Lang;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Dialog titles and single-line labels are StringWidgets; translate before sizing. */
@Mixin(StringWidget.class)
public abstract class StringWidgetTranslateMixin {
	@ModifyVariable(method = "<init>(Lnet/minecraft/network/chat/Component;Lnet/minecraft/client/gui/Font;)V",
		at = @At("HEAD"), argsOnly = true)
	private static Component orqol$translateMessage(Component message) {
		return Lang.translateDialogComponent(message);
	}

	@ModifyVariable(method = "<init>(IILnet/minecraft/network/chat/Component;Lnet/minecraft/client/gui/Font;)V",
		at = @At("HEAD"), argsOnly = true)
	private static Component orqol$translateMessageXY(Component message) {
		return Lang.translateDialogComponent(message);
	}

	@ModifyVariable(method = "<init>(IIIILnet/minecraft/network/chat/Component;Lnet/minecraft/client/gui/Font;)V",
		at = @At("HEAD"), argsOnly = true)
	private static Component orqol$translateMessageXYWH(Component message) {
		return Lang.translateDialogComponent(message);
	}
}

