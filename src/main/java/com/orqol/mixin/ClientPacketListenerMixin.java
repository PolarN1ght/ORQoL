package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.orqol.client.BreakFlickerFilter;
import com.orqol.client.MiningFeedback;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.client.StreakChestHighlights;
import com.orqol.client.StreakTasks;
import com.orqol.net.QuickHomeSync;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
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
 * broken. Only a verified state change can remove a custom note block during mining.
 *
 * <p>Section updates matter as much as single block updates here: a whole 16³ section can be re-sent,
 * so the block under the cursor may be corrected without any single block packet.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	@Inject(method = "handleContainerClose", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/player/LocalPlayer;clientSideCloseContainer()V"), cancellable = true)
	private void orqol$keepNavigatorInventory(ClientboundContainerClosePacket packet, CallbackInfo ci) {
		if (com.orqol.gui.NavigatorReturn.keepInventoryOnServerClose(packet.getContainerId())) ci.cancel();
	}

	// 换维度或重生时会主动关闭旧玩家的容器，不能带回旧背包。
	@Inject(method = "handleRespawn", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/player/LocalPlayer;closeContainer()V"))
	private void orqol$resetNavigatorOnRespawn(CallbackInfo ci) {
		com.orqol.gui.NavigatorReturn.reset();
	}

	@Unique
	private BlockState orqol$previousState;
	@Unique
	private BlockPos orqol$watchedPos;
	@Unique
	private BlockState orqol$watchedPrevious;

	// Transform only this animation's stage before it reaches the renderer. Block
	// updates and the original packet stay intact, including other players' cracks.
	@ModifyExpressionValue(method = "handleBlockDestruction", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/network/protocol/game/ClientboundBlockDestructionPacket;getProgress()I"))
	private int orqol$observeCrack(int stage, ClientboundBlockDestructionPacket packet) {
		if (Minecraft.getInstance().gameMode instanceof MiningFeedback.Listener listener) {
			return listener.orqol$serverCrack(packet.getId(), packet.getPos(), stage);
		}
		return stage;
	}

	@Inject(method = "handleBlockUpdate", at = @At("HEAD"))
	private void orqol$capturePrevious(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
		Minecraft minecraft = Minecraft.getInstance();
		orqol$previousState = minecraft.level == null ? null : minecraft.level.getBlockState(packet.getPos());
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
		CustomBlockItemPredictor.onServerBlockUpdate(Minecraft.getInstance().level, pos, packet.getBlockState());
	}

	@Inject(method = "handleChunkBlocksUpdate", at = @At("HEAD"))
	private void orqol$captureSection(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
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
		var level = Minecraft.getInstance().level;
		if (level != null && CustomBlockItemPredictor.pending()) {
			packet.runUpdates((position, state) -> CustomBlockItemPredictor.onServerBlockUpdate(level, position, state));
		}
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
		StreakChestHighlights.onContentsChanged(packet.containerId(), -1);
		QuickHomeSync.contents(packet.containerId(), packet.items());
	}

	@Inject(method = "handleContainerSetSlot", at = @At("RETURN"))
	private void orqol$scanContainerSlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
		StreakChestHighlights.onContentsChanged(packet.getContainerId(), packet.getSlot());
		QuickHomeSync.slot(packet.getContainerId(), packet.getSlot(), packet.getItem());
	}


	@Inject(method = "handleCommandSuggestions", at = @At("RETURN"))
	private void orqol$homeSuggestions(ClientboundCommandSuggestionsPacket packet, CallbackInfo ci) {
		QuickHomeSync.suggestions((ClientPacketListener) (Object) this, packet);
	}

	@Inject(method = "handleSystemChat", at = @At("RETURN"))
	private void orqol$streakCompletion(ClientboundSystemChatPacket packet, CallbackInfo ci) {
		if (!packet.overlay()) {
			StreakTasks.onSystemMessage(packet.content());
			QuickHomeSync.notice(packet.content());
		}
	}

	@Inject(method = "handleDisguisedChat", at = @At("RETURN"))
	private void orqol$streakChatCompletion(ClientboundDisguisedChatPacket packet, CallbackInfo ci) {
		StreakTasks.onSystemMessage(packet.message());
		QuickHomeSync.notice(packet.message());
	}

	/**
	 * 静默采集（不弹界面）：窗口内到达的「打开界面」包直接取消，客户端不会创建界面。
	 * 提交材料随后从 {@code handleContainerContent} 的包里读，读完立刻回一个关闭包。
	 */
	@Inject(method = "handleOpenScreen", at = @At("HEAD"), cancellable = true)
	private void orqol$silentOpenScreen(ClientboundOpenScreenPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread()
				&& StreakTasks.onSilentOpenScreen(packet.getContainerId(), packet.getType(), packet.getTitle())) {
			ci.cancel();
		}
	}

	@Inject(method = "handleContainerContent", at = @At("HEAD"), cancellable = true)
	private void orqol$silentContainerContent(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread()
				&& StreakTasks.onSilentContainerContent(packet.containerId(), packet.items())) {
			ci.cancel();
		}
	}

	@Inject(method = "handleContainerSetSlot", at = @At("HEAD"), cancellable = true)
	private void orqol$silentContainerSlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread() && StreakTasks.isSilentContainer(packet.getContainerId())) {
			// 首包常为空：把补发的单格内容喂给静默快照，凑齐再结算。
			StreakTasks.onSilentContainerSlot(packet.getSlot(), packet.getItem());
			ci.cancel();
		}
	}
}
