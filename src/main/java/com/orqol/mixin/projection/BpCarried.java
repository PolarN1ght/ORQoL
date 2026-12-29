package com.orqol.mixin.projection;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.orqol.compat.jade.ProjectionMaterials;
import com.orqol.compat.projection.BuildPrintPull;
import com.orqol.compat.projection.GroundPull;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Pseudo @Mixin(targets="com.buildprint.client.carried.CarriedStores",remap=false)
abstract class BpCarriedStores {
	@Unique private static final String READ="read(ILnet/minecraft/world/item/ItemStack;)Lcom/buildprint/client/carried/PullPlan$Store;";
	@Inject(method=READ,at=@At("HEAD"),cancellable=true)
	private static void orqol$boxes(int slot,ItemStack box,CallbackInfoReturnable<Object> cir) {
		if (BuildPrintPull.current()!=null && !BuildPrintPull.shulker(box)) cir.setReturnValue(null);
	}
	@ModifyExpressionValue(method=READ,at=@At(value="INVOKE",ordinal=0,
		target="Lnet/minecraft/resources/Identifier;toString()Ljava/lang/String;"))
	private static String orqol$entry(String carrier,@Local(ordinal=1) ItemStack stack) {
		var request=BuildPrintPull.current();
		return request!=null && request.id().equals(ProjectionMaterials.stockId(stack)) ? request.id() : carrier;
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.carried.CarriedPull",remap=false)
abstract class BpCarried {
	@Inject(method="onLeave",at=@At("HEAD"))
	private static void orqol$clear(CallbackInfo ci) {GroundPull.reset();}
	@ModifyExpressionValue(method="pull",at=@At(value="INVOKE",
		target="Lnet/minecraft/resources/Identifier;toString()Ljava/lang/String;"))
	private static String orqol$target(String carrier) {
		var request=BuildPrintPull.current();
		return request==null ? carrier : request.id();
	}
	// A request by Item alone could fetch arbitrary paper or sticks.
	// Only use enabled methods that let us verify a real menu.
	@Inject(method="offers",at=@At("HEAD"),cancellable=true)
	private static void orqol$menuOnly(@Coerce Object way,@Coerce Object store,boolean shift,CallbackInfoReturnable<Boolean> cir) {
		if (BuildPrintPull.current()!=null) switch (((Enum<?>)way).name()) {
			case "OPEN_MESSAGE","USE_IN_HAND","PLACE_BOX" -> {}
			default -> cir.setReturnValue(false);
		}
	}
	@Inject(method="views",at=@At("HEAD"),cancellable=true)
	private static void orqol$verify(LocalPlayer p,AbstractContainerMenu menu,CallbackInfoReturnable<List<?>> cir) {
		var request=BuildPrintPull.current();
		if (request!=null && (menu!=p.containerMenu || !request.valid(p))) cir.setReturnValue(List.of());
	}
	@ModifyExpressionValue(method="views",at=@At(value="INVOKE",
		target="Lnet/minecraft/resources/Identifier;toString()Ljava/lang/String;"))
	private static String orqol$slot(String carrier,@Local ItemStack stack) {
		var request=BuildPrintPull.current();
		return request!=null && ProjectionMaterials.matches(stack,request.id()) ? request.id() : carrier;
	}
	// Count only this design in the blueprint and the player's inventory.
	@WrapOperation(method="toGet",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/ItemStack;getItem()Lnet/minecraft/world/item/Item;"))
	private static Item orqol$demand(ItemStack stack,Operation<Item> original) {
		var request=BuildPrintPull.current();
		return request==null || request.id().equals(ProjectionMaterials.displayId(stack)) ? original.call(stack) : Items.AIR;
	}
	@WrapOperation(method="loose",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/ItemStack;getItem()Lnet/minecraft/world/item/Item;"))
	private static Item orqol$held(ItemStack stack,Operation<Item> original) {
		var request=BuildPrintPull.current();
		return request==null || ProjectionMaterials.matches(stack,request.id()) ? original.call(stack) : Items.AIR;
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.carried.CarriedPull$Job",remap=false)
abstract class BpCarriedJob {
	@WrapOperation(method="finish",at=@At(value="INVOKE",target="Lcom/buildprint/client/carried/PullPlan;failed(Lcom/buildprint/client/carried/PullPlan$Step;)V"))
	private void orqol$failed(@Coerce Object plan,@Coerce Object step,Operation<Void> original) {
		if (!GroundPull.retry(orqol$request,this,step)) original.call(plan,step);
	}
	@Unique private BuildPrintPull.Request orqol$request;
	@Inject(method="<init>",at=@At("RETURN"))
	private void orqol$remember(CallbackInfo ci) {orqol$request=BuildPrintPull.current();}

	@WrapMethod(method="click")
	private void orqol$select(Minecraft mc,LocalPlayer p,Operation<Void> original) {
		if (orqol$request==null) original.call(mc,p);
		else BuildPrintPull.during(orqol$request,()->original.call(mc,p));
	}
	@ModifyExpressionValue(method="click",at=@At(value="INVOKE",target="Lnet/minecraft/resources/Identifier;toString()Ljava/lang/String;"))
	private String orqol$target(String carrier) {return orqol$request==null ? carrier : orqol$request.id();}

	// Do not deposit unrelated inventory in the source shulker to make room.
	@ModifyExpressionValue(method="click",at=@At(value="INVOKE",target="Lcom/buildprint/client/carried/PutPlan;low(I)Z"))
	private boolean orqol$noPut(boolean low) {return orqol$request==null && low;}

	@WrapOperation(method="click",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/ItemStack;getItem()Lnet/minecraft/world/item/Item;"),require=2)
	private Item orqol$received(ItemStack stack,Operation<Item> original) {
		return orqol$request==null || ProjectionMaterials.matches(stack,orqol$request.id()) ? original.call(stack) : Items.AIR;
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.carried.BoxDrop",remap=false)
abstract class BpBoxDrop {
	@Inject(method="allowed",at=@At("RETURN"))
	private static void orqol$allowed(Minecraft mc,CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValue()) GroundPull.blocked(mc.player);
	}
	@Inject(method="place",at=@At("HEAD"),cancellable=true)
	private static void orqol$cooldown(Minecraft mc,LocalPlayer player,int slot,CallbackInfoReturnable<Object> cir) {
		if (GroundPull.cooling(player,slot)) cir.setReturnValue(null);
	}
	@ModifyExpressionValue(method="place",at=@At(value="INVOKE",target="Lcom/buildprint/client/assist/HotbarSlots;hold(Lnet/minecraft/client/Minecraft;Lnet/minecraft/client/player/LocalPlayer;I)I"))
	private static int orqol$hold(int slot) {
		if (slot<0) GroundPull.note("请腾出一个未受保护的快捷栏槽位");
		return slot;
	}
}

@Pseudo @Mixin(targets="com.buildprint.client.carried.BoxSpot",remap=false)
abstract class BpBoxSpot {
	@Inject(method="choose",at=@At("HEAD"),cancellable=true)
	private static void orqol$first(@Coerce Object world,@Coerce Object body,boolean midAir,CallbackInfoReturnable<Object> cir) {
		if (BuildPrintPull.current()==null) return;
		GroundPull.note("脚边缺少能开盖并安全回收的落盒位置");
		if (midAir) {
			var spot=GroundPull.supported(world,body);
			if (spot!=null) cir.setReturnValue(spot);
		}
	}
	@Inject(method="safe",at=@At("RETURN"))
	private static void orqol$safe(CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValue()) GroundPull.note("附近有液体、漏斗等危险位置或接近建筑高度限制");
	}
}
