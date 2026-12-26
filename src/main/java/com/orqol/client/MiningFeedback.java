package com.orqol.client;

import com.orqol.blocks.MiningMaterials;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/** One accepted START on a pack-matched note block. Owned by the current game mode. */
public final class MiningFeedback {
	public interface Listener {
		void orqol$ack(int sequence);
		void orqol$verified(BlockPos pos, BlockState state);
		int orqol$serverCrack(int id, BlockPos pos, int stage);
	}

	// Some proxies coalesce or omit acknowledgements. Only a would-be early STOP waits.
	private static final int ACK_LIMIT = 10;
	public final ClientLevel level;
	public final BlockPos pos;
	public final BlockState state;
	public final BlockState reference;
	public final int slot;
	public final int sequence;
	private int ticks;
	private boolean acknowledged;
	private int responseTicks;
	private final ItemStack tool;
	private final Cracks cracks = new Cracks();
	private boolean pending;
	private boolean continued;
	private float visual;


	public MiningFeedback(Minecraft client, BlockPos pos, BlockState state, BlockState reference, int sequence) {
		level = client.level;
		this.pos = pos.immutable();
		this.state = state;
		this.reference = reference;
		this.sequence = sequence;
		slot = client.player.getInventory().getSelectedSlot();
		tool = client.player.getMainHandItem().copy();
		var connection = client.getConnection();
		var info = connection == null ? null : connection.getPlayerInfo(client.player.getUUID());
		if (info != null) responseTicks = Math.clamp((info.getLatency() + 49L) / 50L, 0, ACK_LIMIT);
	}

	public void acknowledge(int through) {
		if (!acknowledged && through >= sequence) {
			acknowledged = true;
			responseTicks = Math.min(ticks, ACK_LIMIT);
		}
	}

	/**
	 * Both the level renderer and the HUD read this one timeline. Packet handlers
	 * may start stage zero, then only a mining tick advances it. Stage -1 belongs
	 * to the end of this local attempt, never to a late animation sample.
	 */
	public static final class Cracks {
		private int shown = -1;
		private int server = -1;
		private boolean catchingUp;

		public int shown() {
			return shown;
		}

		public int packet(int value) {
			if (value >= 0 && value <= 9) {
				server = Math.max(server, value);
				if (shown < 0) shown = 0;
			}
			return shown;
		}

		public void tick(int local, boolean estimating) {
			int target = Math.max(local, server);
			// A delayed high sample catches up over several ticks. An ordinary
			// acknowledged dig retains the reference material's exact stages.
			if (estimating) catchingUp = true;
			int limit = catchingUp ? shown + 1 : Math.max(local, shown + 1);
			shown = Math.max(shown, Math.min(target, limit));
			if (!estimating && shown >= target) catchingUp = false;
		}
	}

	public int serverCrack(int stage) {
		return cracks.packet(stage);
	}

	public boolean sameTarget(Minecraft client, BlockPos target) {
		if (client.level != level || !pos.equals(target) || !BreakFlickerFilter.enabled(client)
				|| client.level.getBlockState(pos) != state || client.player.getInventory().getSelectedSlot() != slot
				|| MiningMaterials.reference(state) != reference) return false;
		ItemStack held = client.player.getMainHandItem();
		if (ItemStack.isSameItemSameComponents(tool, held) || cosmeticRefresh(tool, held)) return true;
		return samePolymerTool(held);
	}

	private boolean samePolymerTool(ItemStack held) {
		if (!ItemStack.isSameItem(tool, held) || !tool.isDamageableItem()) return false;
		var id = CustomBlockItemPredictor.polymerId(tool);
		return id != null && id.equals(CustomBlockItemPredictor.polymerId(held))
			&& Objects.equals(tool.get(DataComponents.ITEM_MODEL), held.get(DataComponents.ITEM_MODEL))
			&& Objects.equals(tool.get(DataComponents.CUSTOM_NAME), held.get(DataComponents.CUSTOM_NAME))
			&& Objects.equals(tool.get(DataComponents.ENCHANTMENTS), held.get(DataComponents.ENCHANTMENTS));
	}

	// STOP clears vanilla's float immediately, even when the note block is still
	// there. Keep only the picture through the existing cooldown and one retry.
	public void waitForRemoval() {
		pending = true;
	}

	public boolean pending() {
		return pending;
	}

	public void inherit(MiningFeedback prior) {
		if (prior.pending && prior.continued) return;
		cracks.shown = prior.cracks.shown;
		cracks.catchingUp = true;
		visual = prior.visual;
		continued = prior.pending || prior.continued;
	}

	public boolean waitingTick() {
		int previous = stage();
		cracks.tick(8, true);
		return previous != stage();
	}

	/** Don't finish a fast local dig before the server can report its mining rate.
	 * Acknowledgement only releases this guard. It never means the block broke. */
	public float advance(Minecraft client, float actual, float step) {
		ticks++;
		boolean waiting = !acknowledged && ticks <= ACK_LIMIT && actual + step >= 1;
		boolean estimating = step == 0 || (!acknowledged && ticks <= ACK_LIMIT);
		if (estimating) {
			// During the round trip even the first positive sample can be the
			// unsuppressed tool speed. Don't draw half a log on that first tick.
			int latency = acknowledged ? responseTicks : Math.max(responseTicks, Math.min(ticks, ACK_LIMIT));
			visual = nextEstimate(visual, step == 0 ? estimate(client) : step, latency);
		} else {
			visual = Math.min(0.9F, actual + step);
		}
		boolean finishing = !waiting && actual + step >= 1;
		int target = finishing ? 8 : visual > 0 ? (int) (visual * 10) : -1;
		cracks.tick(target, estimating || finishing);
		return waiting ? 0 : step;
	}

	public static float nextEstimate(float previous, float step, int responseTicks) {
		if (!(step > 0) || !Float.isFinite(step)) return previous;
		float duration = Math.max(1, 1 / step) + responseTicks;
		return Math.min(0.89F, previous + (1 - previous) / duration);
	}

	public int stage() {
		return cracks.shown();
	}

	/** A zero player rate was common even on logs that the server removed. Estimate
	 * the overlay from the actual tool only. Don't change player attributes or effects. */
	private float estimate(Minecraft client) {
		var player = client.player;
		float hardness = reference.getDestroySpeed(level, pos);
		if (hardness <= 0 || !player.mayBuild()) return 0;
		ItemStack held = player.getMainHandItem();
		float speed = held.getDestroySpeed(reference);
		if (speed == 0) {
			var tool = held.getItem().components().get(DataComponents.TOOL);
			speed = tool == null ? 1 : tool.getMiningSpeed(reference);
		}
		if (speed > 1) speed += (float) player.getAttributeValue(Attributes.MINING_EFFICIENCY);
		var fatigue = player.getEffect(net.minecraft.world.effect.MobEffects.MINING_FATIGUE);
		if (fatigue != null) {
			float factor = (float) Math.pow(0.3, fatigue.getAmplifier() + 1);
			if (factor > 0) speed *= factor;
		}
		if (MobEffectUtil.hasDigSpeed(player)) speed *= 1 + 0.2F * (MobEffectUtil.getDigSpeedAmplification(player) + 1);
		if (player.isEyeInFluid(FluidTags.WATER)) speed *= (float) player.getAttributeValue(Attributes.SUBMERGED_MINING_SPEED);
		if (!player.onGround()) speed /= 5;
		return speed / hardness / (player.hasCorrectToolForDrops(reference) ? 30 : 100);
	}

	/** Called only when vanilla detected a component difference in the same slot.
	 * Keep the exact tool rules, enchantments, Polymer data and all other identity checks. */
	public static boolean cosmeticRefresh(ItemStack previous, ItemStack current) {
		if (previous.isEmpty() || !previous.isDamageableItem() || !ItemStack.isSameItem(previous, current)) return false;
		if (previous.getDamageValue() == current.getDamageValue()
				&& java.util.Objects.equals(previous.get(DataComponents.LORE), current.get(DataComponents.LORE))) return false;
		ItemStack normalized = current.copy();
		normalized.set(DataComponents.DAMAGE, previous.get(DataComponents.DAMAGE));
		normalized.set(DataComponents.LORE, previous.get(DataComponents.LORE));
		return ItemStack.isSameItemSameComponents(previous, normalized);
	}
}
