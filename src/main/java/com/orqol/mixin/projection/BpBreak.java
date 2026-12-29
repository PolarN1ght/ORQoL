package com.orqol.mixin.projection;

import com.orqol.compat.projection.BuildPrintBreakTool;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo @Mixin(targets="com.buildprint.client.assist.DestroyAssist",remap=false)
abstract class BpBreak {
	@Shadow static boolean aboutToBreak(Inventory inv,int slot) {throw new AssertionError();}
	@Shadow private static Holder<Enchantment> enchantment(Minecraft mc,ResourceKey<Enchantment> key) {throw new AssertionError();}

	// Both start and continue pass the real world state here, after the creative check.
	@Inject(method="equipBestTool",at=@At(value="INVOKE",
		target="Lnet/minecraft/client/player/LocalPlayer;getInventory()Lnet/minecraft/world/entity/player/Inventory;"),cancellable=true)
	private static void orqol$equip(Minecraft mc,LocalPlayer player,BlockState state,CallbackInfoReturnable<Boolean> cir) {
		var tool=BuildPrintBreakTool.forState(state);
		if (tool==null) return;
		var inv=player.getInventory();
		int slot=tool.choose(inv,true,enchantment(mc,Enchantments.SILK_TOUCH),
			enchantment(mc,Enchantments.EFFICIENCY),i->aboutToBreak(inv,i));
		cir.setReturnValue(tool.equip(mc,slot));
	}

	@Inject(method="fastestTool",at=@At("HEAD"),cancellable=true)
	private static void orqol$fastest(Minecraft mc,Inventory inv,BlockState state,CallbackInfoReturnable<Integer> cir) {
		var tool=BuildPrintBreakTool.forState(state);
		if (tool!=null)
			cir.setReturnValue(tool.choose(inv,false,null,enchantment(mc,Enchantments.EFFICIENCY),
				i->aboutToBreak(inv,i)));
	}
}
