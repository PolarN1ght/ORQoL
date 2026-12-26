package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.orqol.blocks.CustomBlockRules;
import com.orqol.client.BlockPlacePredictor;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.client.SmartBlockHands;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A menu, a rejected use, or a block merely resting in the other hand must not accelerate clicks. */
@Mixin(Minecraft.class)
public abstract class MinecraftRightClickDelayMixin {
	@Shadow private int rightClickDelay;
	@Unique private SmartBlockHands orqol$hands;

	// The first invocation consumes a new key press, the second is the held-key repeat.
	// This also handles release + press within the same client tick.
	@Inject(method = "handleKeybinds", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/Minecraft;startUseItem()V", ordinal = 0))
	private void orqol$newUsePress(CallbackInfo ci) {
		if (orqol$hands != null) orqol$hands.reset();
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void orqol$releaseUse(CallbackInfo ci) {
		Minecraft client = (Minecraft) (Object) this;
		if (orqol$hands != null && orqol$hands.active() && (client.level == null || client.player == null
				|| client.gui.screen() != null || !client.options.keyUse.isDown())) orqol$hands.reset();
	}

	@ModifyExpressionValue(method = "startUseItem", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/InteractionHand;values()[Lnet/minecraft/world/InteractionHand;"))
	private InteractionHand[] orqol$selectHands(InteractionHand[] vanilla) {
		if (orqol$hands == null) orqol$hands = new SmartBlockHands();
		return orqol$hands.select((Minecraft) (Object) this, vanilla);
	}

	// A server-only tool can return PASS locally. Do not follow its block packet by
	// casting a rod, emptying a bucket or sending a second generic item action.
	@WrapOperation(method = "startUseItem", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;useItem(Lnet/minecraft/world/entity/player/Player;"
			+ "Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;"))
	private InteractionResult orqol$skipToolFallback(MultiPlayerGameMode mode, net.minecraft.world.entity.player.Player player,
			InteractionHand hand, Operation<InteractionResult> original) {
		return orqol$hands != null && orqol$hands.selectedTool() ? InteractionResult.PASS : original.call(mode, player, hand);
	}

	@WrapOperation(method = "startUseItem", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;useItemOn(Lnet/minecraft/client/player/LocalPlayer;"
			+ "Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
	private InteractionResult orqol$fastPlace(MultiPlayerGameMode mode, LocalPlayer player, InteractionHand hand,
			BlockHitResult hit, Operation<InteractionResult> original) {
		boolean track = orqol$hands != null && orqol$hands.trackBuilding(player, hand);
		boolean fast = OrqolConfig.get().customBlockFastPlace && CustomBlockRules.enabled() && !player.isSecondaryUseActive()
			&& BlockPlacePredictor.isBlock(player.getItemInHand(hand))
			&& CustomBlockRules.buildingSurface(player.level().getBlockState(hit.getBlockPos()));
		if (!fast && !track) return original.call(mode, player, hand, hit);
		var target = hit.getBlockPos().relative(hit.getDirection());
		var before = player.level().getBlockState(target);
		InteractionResult result = original.call(mode, player, hand, hit);
		if (before.canBeReplaced() && player.level().getBlockState(target) != before) {
			if (track) orqol$hands.placed(hand);
			// A jump needs one support, not an immediate retry inside the player.
			if (fast && !(BlockPlacePredictor.underfoot(player, hit)
					&& CustomBlockItemPredictor.previewAt(player.level(), target))) rightClickDelay = 0;
		} else if (track && before.isAir() && result == InteractionResult.PASS) {
			orqol$hands.pendingLog(hand, target);
		}
		return result;
	}
}
