package com.orqol.mixin;

import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.DisconnectionDetails;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 读取原版断开界面的父界面与断开详情，供 OR+ 的原生 BeyondDisconnectedScreen 复用。 */
@Mixin(DisconnectedScreen.class)
public interface DisconnectedScreenAccessor {
	@Accessor("parent")
	Screen orqol$parent();

	@Accessor("details")
	DisconnectionDetails orqol$details();
}
