package com.orqol.mixin;

import com.orqol.blocks.CustomBlockRules;
import com.orqol.blocks.OrqolBlockRegistry;
import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

/**
 * Fast place: removes the 4 tick right-click cooldown when placing blocks against Origin Realms
 * furniture, so holding the button keeps building instead of stopping after every block.
 *
 * <p>Only affects the case the cooldown actually hurts here (a block item against a custom note
 * block); every other interaction keeps vanilla pacing.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftRightClickDelayMixin {
	@Shadow
	private int rightClickDelay;

	@Inject(method = "startUseItem", at = @At("TAIL"))
	private void orqol$fastPlace(CallbackInfo ci) {
		if (!OrqolConfig.get().customBlockFastPlace || !OrqolGate.isOriginRealms()) {
			return;
		}
		Minecraft minecraft = (Minecraft) (Object) this;
		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null || !(minecraft.hitResult instanceof BlockHitResult hit)) {
			return;
		}
		if (!(player.getMainHandItem().getItem() instanceof BlockItem)
			&& !(player.getOffhandItem().getItem() instanceof BlockItem)) {
			return;
		}
		BlockState state = minecraft.level.getBlockState(hit.getBlockPos());
		if (!(state.getBlock() instanceof NoteBlock)) {
			return;
		}
		Optional<OrqolBlockRegistry.CustomBlock> custom = OrqolBlockRegistry.find(state);
		if (CustomBlockRules.shouldSwallowInteraction(custom.isPresent(),
				custom.map(OrqolBlockRegistry.CustomBlock::intractable).orElse(false),
				CustomBlockRules.isVanillaDefaultState(state))) {
			rightClickDelay = 0;
		}
	}
}
