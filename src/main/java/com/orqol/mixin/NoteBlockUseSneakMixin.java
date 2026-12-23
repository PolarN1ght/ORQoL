package com.orqol.mixin;

import com.orqol.blocks.CustomBlockRules;
import com.orqol.blocks.OrqolBlockRegistry;
import com.orqol.blocks.OrqolGate;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Locale;
import java.util.Optional;

/**
 * Makes the server treat a right-click on an Origin Realms furniture note block as if the player were
 * sneaking, so the click reaches the held item instead of tuning the note.
 *
 * <p>The decision is made by the <em>server</em>: {@code ServerPlayerGameMode#useItemOn} skips the
 * block interaction when {@code player.isSecondaryUseActive()} is true, and that flag is fed by the
 * {@code ServerboundPlayerInputPacket} input record. So the client sends one input packet with
 * {@code shift=true} right before the use packet and the real input right after it; the player's own
 * input, movement and pose are untouched, and the server sees the same sequence a real sneak produces.
 *
 * <p>Only used for custom (non-clickable) note blocks while something is held; vanilla note blocks and
 * clickable custom blocks keep their normal interaction. Disable with {@code /orqol interact sneak off}.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class NoteBlockUseSneakMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Unique
	private Input orqol$realInput;

	/** Polymer ids already reported in the log, so the bypass is visible without spamming. */
	@Unique
	private static final java.util.Set<String> orqol$loggedRawServerIds = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * Vanilla falls back to the off hand when the main hand interaction does nothing. When the main
	 * hand holds an Origin Realms custom block item (a Polymer item, so the client cannot place it),
	 * that fallback puts a ghost block on screen — e.g. whatever vanilla block sits in the off hand —
	 * which the server never accepts. Skip it; the custom block itself is previewed by
	 * {@link CustomBlockItemPredictor}.
	 */
	@Inject(method = "useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;"
		+ "Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;",
		at = @At("HEAD"), cancellable = true)
	private void orqol$skipOffhandGhost(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
			CallbackInfoReturnable<InteractionResult> cir) {
		if (hand != InteractionHand.OFF_HAND || !OrqolGate.isOriginRealms()) {
			return;
		}
		if (CustomBlockItemPredictor.polymerId(player.getMainHandItem()) != null) {
			cir.setReturnValue(InteractionResult.PASS);
		}
	}

	@Inject(method = "useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;"
		+ "Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;",
		at = @At("HEAD"))
	private void orqol$pretendSneaking(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
			CallbackInfoReturnable<InteractionResult> cir) {
		orqol$realInput = null;
		if (OrqolConfig.get().safeMode
			|| !OrqolConfig.get().customBlockServerSneak || !OrqolGate.isOriginRealms()) {
			return;
		}
		if (player.isSecondaryUseActive() || player.input == null || minecraft.getConnection() == null) {
			return;
		}
		ItemStack held = player.getItemInHand(hand);
		if (held.isEmpty()) {
			return;
		}
		// Origin Realms 的钓鱼桶：拿着钓上鱼的钓竿右键「钓鱼桶」方块，由服务器处理存鱼；
		// 拿着空桶右键则是把里面的鱼舀出来。这两个场景都必须让 useItemOn 原样发给服务器——
		// 伪潜行会让 ServerPlayerGameMode 跳过方块交互，鱼就永远放不进去 / 舀不出来。
		// 凿子同理：右键家具方块由服务端处理（打开定制/改样式），伪潜行会让它落到手持物品上而失效。
		if (orqol$needsRawServerInteraction(held)) {
			return;
		}
		BlockState state = player.level().getBlockState(hit.getBlockPos());
		if (!(state.getBlock() instanceof NoteBlock)) {
			return;
		}
		Optional<OrqolBlockRegistry.CustomBlock> custom = OrqolBlockRegistry.find(state);
		if (!CustomBlockRules.shouldSwallowInteraction(custom.isPresent(),
				custom.map(OrqolBlockRegistry.CustomBlock::intractable).orElse(false),
				CustomBlockRules.isVanillaDefaultState(state))) {
			return;
		}
		Input real = player.input.keyPresses;
		if (real == null || real.shift()) {
			return;
		}
		minecraft.getConnection().send(new ServerboundPlayerInputPacket(new Input(real.forward(),
			real.backward(), real.left(), real.right(), real.jump(), true, real.sprint())));
		orqol$realInput = real;
	}

	@Inject(method = "useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;"
		+ "Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;",
		at = @At("RETURN"))
	private void orqol$restoreInput(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
			CallbackInfoReturnable<InteractionResult> cir) {
		Input real = orqol$realInput;
		orqol$realInput = null;
		BlockPlacePredictor.tryPredict(minecraft, player, hand, hit);
		CustomBlockItemPredictor.onUseItem(minecraft, hand, hit, cir.getReturnValue());
		if (real == null || minecraft.getConnection() == null) {
			return;
		}
		minecraft.getConnection().send(new ServerboundPlayerInputPacket(real));
	}

	/**
	 * 必须原样交给服务器的方块交互：钓鱼桶（钓上鱼的竿 / 水桶）和凿子。
	 *
	 * <p>识别依据是 Polymer 物品 id（{@code $polymer:stack.id}）：野外钓竿就是
	 * {@code minecraft:fishing_rod} 的 Polymer 物品，舀鱼用的是水桶（原版水桶或 Polymer 水桶），
	 * 凿子是服务器自定义物品（id 形如 {@code originrealms:chisel}，名字兜底「Chisel / 凿子」）。
	 * 只在第一次遇到某个 id 时打一行日志，方便服务器换了命名后还能从日志里看出来。
	 */
	@Unique
	private static boolean orqol$needsRawServerInteraction(ItemStack stack) {
		String polymer = CustomBlockItemPredictor.polymerId(stack);
		if (polymer != null) {
			String id = polymer.toLowerCase(Locale.ROOT);
			boolean fishingRod = id.contains("fishing_rod");
			boolean waterBucket = id.equals("minecraft:water_bucket") || id.endsWith(":water_bucket")
				|| id.endsWith("/water_bucket");
			boolean chisel = id.endsWith("chisel") || id.contains(":chisel") || orqol$namedChisel(stack);
			if (fishingRod || waterBucket || chisel) {
				if (orqol$loggedRawServerIds.add(id)) {
					com.orqol.OrQol.LOGGER.info("[ORQoL] raw server interaction bypass enabled for {}", id);
				}
				return true;
			}
		}
		return stack.is(Items.WATER_BUCKET);
	}

	@Unique
	private static boolean orqol$namedChisel(ItemStack stack) {
		String name = stack.getHoverName().getString().trim();
		return name.equalsIgnoreCase("chisel") || name.equals("凿子");
	}
}
