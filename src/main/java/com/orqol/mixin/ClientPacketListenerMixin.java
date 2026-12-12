package com.orqol.mixin;

import com.orqol.client.BlockPlacePredictor;
import com.orqol.client.BreakFlickerFilter;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.client.TooltipScanner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Feeds the placement predictor (a server answer ends its guessing) and the {@code /orqol watch} log.
 *
 * <p>The server's block updates are applied untouched: they are the authority on whether a custom
 * block is still there, and swallowing one (as an earlier attempt did) leaves a block that can never be
 * broken. Anti flash work happens on the client prediction side instead
 * ({@link BreakFlickerFilter#capDestroyProgress}).
 *
 * <p>Section updates matter as much as single block updates here: a whole 16³ section can be re-sent,
 * so the block under the cursor may be corrected without any single block packet.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	@Unique
	private BlockState orqol$previousState;
	@Unique
	private BlockPos orqol$watchedPos;
	@Unique
	private BlockState orqol$watchedPrevious;

	@Inject(method = "handleBlockUpdate", at = @At("HEAD"))
	private void orqol$capturePrevious(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
		Minecraft minecraft = Minecraft.getInstance();
		orqol$previousState = minecraft.level == null ? null : minecraft.level.getBlockState(packet.getPos());
		BlockPlacePredictor.onServerBlockUpdate();
	}

	@Inject(method = "handleBlockUpdate", at = @At("RETURN"))
	private void orqol$afterBlockUpdate(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
		BlockState previous = orqol$previousState;
		orqol$previousState = null;
		if (previous == null) {
			return;
		}
		BlockPos pos = packet.getPos();
		BreakFlickerFilter.logServerUpdate(Minecraft.getInstance(), pos, previous, packet.getBlockState());
		CustomBlockItemPredictor.onServerBlockUpdate(pos, packet.getBlockState());
	}

	@Inject(method = "handleChunkBlocksUpdate", at = @At("HEAD"))
	private void orqol$captureSection(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
		BlockPlacePredictor.onServerBlockUpdate();
		Minecraft minecraft = Minecraft.getInstance();
		orqol$watchedPos = null;
		orqol$watchedPrevious = null;
		if (minecraft.level != null && minecraft.hitResult instanceof BlockHitResult hit) {
			orqol$watchedPos = hit.getBlockPos();
			orqol$watchedPrevious = minecraft.level.getBlockState(orqol$watchedPos);
		}
	}

	@Inject(method = "handleChunkBlocksUpdate", at = @At("RETURN"))
	private void orqol$afterSection(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
		BlockPos pos = orqol$watchedPos;
		BlockState previous = orqol$watchedPrevious;
		orqol$watchedPos = null;
		orqol$watchedPrevious = null;
		Minecraft minecraft = Minecraft.getInstance();
		if (pos == null || previous == null || minecraft.level == null) {
			return;
		}
		BreakFlickerFilter.logServerUpdate(minecraft, pos, previous, minecraft.level.getBlockState(pos));
	}

	/**
	 * Any change of container contents means the client now holds item text it did not build yet; the
	 * scanner builds those tooltips on the next tick, so the dictionary no longer depends on the mouse.
	 */
	@Inject(method = "handleContainerContent", at = @At("RETURN"))
	private void orqol$scanContainerContent(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
		TooltipScanner.requestScan();
	}

	@Inject(method = "handleContainerSetSlot", at = @At("RETURN"))
	private void orqol$scanContainerSlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
		TooltipScanner.requestScan();
	}

	@Inject(method = "handleOpenScreen", at = @At("RETURN"))
	private void orqol$scanOpenScreen(ClientboundOpenScreenPacket packet, CallbackInfo ci) {
		TooltipScanner.requestScan();
	}

	@Inject(method = "handleSetPlayerInventory", at = @At("RETURN"))
	private void orqol$scanPlayerInventory(ClientboundSetPlayerInventoryPacket packet, CallbackInfo ci) {
		TooltipScanner.requestScan();
	}

	/**
	 * 静默采集（不弹界面）：窗口内到达的「打开界面」包直接取消，客户端不会创建界面。
	 * 提交材料随后从 {@code handleContainerContent} 的包里读，读完立刻回一个关闭包。
	 */
	@Inject(method = "handleOpenScreen", at = @At("HEAD"), cancellable = true)
	private void orqol$silentOpenScreen(ClientboundOpenScreenPacket packet, CallbackInfo ci) {
		if (com.orqol.client.StreakTasks.onSilentOpenScreen(packet.getContainerId(), packet.getTitle())) {
			ci.cancel();
		}
	}

	@Inject(method = "handleContainerContent", at = @At("HEAD"), cancellable = true)
	private void orqol$silentContainerContent(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
		if (com.orqol.client.StreakTasks.onSilentContainerContent(packet.containerId(), packet.items())) {
			ci.cancel();
		}
	}

	@Inject(method = "handleContainerSetSlot", at = @At("HEAD"), cancellable = true)
	private void orqol$silentContainerSlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
		if (com.orqol.client.StreakTasks.isSilentContainer(packet.getContainerId())) {
			// 首包常为空：把补发的单格内容喂给静默快照，凑齐再结算。
			com.orqol.client.StreakTasks.onSilentContainerSlot(packet.getSlot(), packet.getItem());
			ci.cancel();
		}
	}
}
