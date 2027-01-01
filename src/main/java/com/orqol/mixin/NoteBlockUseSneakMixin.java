package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.orqol.blocks.CustomBlockRules;
import com.orqol.client.BlockPlacePredictor;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Scope simulated sneak to a single, verified placement and restore even on a cancelled use. */
@Mixin(MultiPlayerGameMode.class)
public abstract class NoteBlockUseSneakMixin {
	// Use the exact sequence of the hand placing the support. An earlier hand's
	// AIR update and ACK must not tear it down while this action is outstanding.
	@ModifyExpressionValue(method = "lambda$useItemOn$0", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;performUseItemOn("
			+ "Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;"
			+ "Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
	private InteractionResult orqol$predictSupport(InteractionResult result,
			@Local(argsOnly = true) LocalPlayer player, @Local(argsOnly = true) InteractionHand hand,
			@Local(argsOnly = true) BlockHitResult hit, @Local(argsOnly = true) int sequence) {
		// A real crouch bypasses hand selection and synthetic inputs in the outer
		// hooks. The vanilla-selected hand still needs its own support prediction.
		if (!CustomBlockRules.resultAllowsPlacement(result) || !BlockPlacePredictor.underfoot(player, hit)
				|| !CustomBlockRules.enabled()) return result;
		var client = Minecraft.getInstance();
		var cfg = OrqolConfig.get();
		if (client.player != player || client.getConnection() == null || cfg.safeMode
				|| !cfg.customBlockPredict || !cfg.customBlockInstantPlace) return result;
		return CustomBlockItemPredictor.onUseItem(client, hand, hit, result, sequence)
			? InteractionResult.SUCCESS : result;
	}

	@WrapMethod(method = "useItemOn")
	private InteractionResult orqol$useOnBlock(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
			Operation<InteractionResult> original) {
		if (!CustomBlockRules.enabled()) return original.call(player, hand, hit);
		Minecraft client = Minecraft.getInstance();
		var connection = client.getConnection();
		if (player != client.player || client.level == null || connection == null || player.isSpectator()) {
			return original.call(player, hand, hit);
		}
		OrqolConfig cfg = OrqolConfig.get();
		// Vanilla sends the block packet even if useWithoutItem consumes the click.
		// Stop before prediction, without a swing or a second attempt from the off hand.
		if (!cfg.safeMode && player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty()
				&& hit.getType() == HitResult.Type.BLOCK
				&& CustomBlockRules.buildingSurface(client.level.getBlockState(hit.getBlockPos()))) {
			return InteractionResult.CONSUME;
		}
		if (player.isSecondaryUseActive()) return original.call(player, hand, hit);
		Input input = player.input == null ? null : player.input.keyPresses;
		boolean sneak = !cfg.safeMode && cfg.customBlockServerSneak && input != null && !input.shift()
			&& BlockPlacePredictor.canBuild(player, hand, hit);
		InteractionResult result;
		if (sneak) {
			connection.send(new ServerboundPlayerInputPacket(new Input(input.forward(), input.backward(),
				input.left(), input.right(), input.jump(), true, input.sprint())));
		}
		try {
			result = original.call(player, hand, hit);
		} finally {
			if (sneak) connection.send(new ServerboundPlayerInputPacket(input));
		}
		boolean placed = CustomBlockItemPredictor.onUseItem(client, hand, hit, result);
		// Only a verified proxy placement owns this click. Other Polymer items, including
		// shovels used alongside a brush, keep the normal fallback on every block.
		if (placed && hand == InteractionHand.MAIN_HAND && BlockPlacePredictor.isBlock(player.getOffhandItem())) {
			return InteractionResult.SUCCESS;
		}
		return result;
	}
}
