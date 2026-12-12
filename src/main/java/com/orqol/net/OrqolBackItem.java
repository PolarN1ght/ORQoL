package com.orqol.net;

import com.orqol.OrQol;
import io.netty.buffer.Unpooled;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Turns the item blob of a {@code SetBackItem} packet into an {@link ItemStack}.
 *
 * <p>The Origin Realms server does not serialise the stack with our client's registries: it is an
 * older server behind a protocol translator, so numeric item ids and the tail of the component
 * registry do not line up with 26.3. Decoding the bytes with {@code ItemStack.OPTIONAL_STREAM_CODEC}
 * either fails half way ("Expected non-null compound tag") or, worse, resolves the id to a different
 * item (a village map instead of a firework star).
 *
 * <p>Every Origin Realms custom item is a Polymer stack, and the server embeds that stack as NBT in
 * the {@code minecraft:custom_data} component: {@code {"$polymer:stack": {"id": "...",
 * "components": {...}}}}. Component names are stable across versions, so rebuilding the stack from
 * that compound is both accurate and independent of the server's registry numbering.
 */
public final class OrqolBackItem {
	private static final String POLYMER_KEY = "$polymer:stack";
	/** Payloads are small; refuse to scan anything unreasonable. */
	private static final int MAX_SCAN = 64 * 1024;
	private static int polymerHits;
	private static int fallbacks;
	private static boolean loggedSnapshot;

	private OrqolBackItem() {
	}

	/**
	 * @param data       the raw payload bytes
	 * @param from       offset of the item blob (just after the entity id)
	 * @param count      item count read from the blob header, used when the polymer stack omits it
	 * @param registry   buffer whose registry access is reused for the vanilla fallback
	 */
	public static ItemStack decode(byte[] data, int from, int count, net.minecraft.core.RegistryAccess registries) {
		ItemStack polymer = fromPolymer(data, from, count);
		if (polymer != null) {
			if (polymerHits == 0) {
				OrQol.LOGGER.info("[ORQoL] decoded a back item from the embedded polymer stack: {}",
					BuiltInRegistries.ITEM.getKey(polymer.getItem()) + " x" + polymer.getCount()
						+ " cmd=" + polymer.get(net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA));
			}
			polymerHits++;
			return polymer;
		}
		ItemStack vanilla = fromVanilla(data, from, registries);
		if (!loggedSnapshot) {
			loggedSnapshot = true;
			OrQol.LOGGER.info("[ORQoL] no polymer stack in payload ({} bytes), vanilla decode gave {}",
				data.length - from, vanilla.isEmpty() ? "<empty>" : BuiltInRegistries.ITEM.getKey(vanilla.getItem()));
		}
		if (!vanilla.isEmpty()) {
			fallbacks++;
		}
		return vanilla;
	}

	public static String stats() {
		return polymerHits + " polymer, " + fallbacks + " vanilla";
	}

	private static ItemStack fromPolymer(byte[] data, int from, int count) {
		int limit = Math.min(data.length, from + MAX_SCAN);
		for (int off = Math.max(0, from); off < limit; off++) {
			if (data[off] != 10) { // TAG_Compound
				continue;
			}
			CompoundTag root = readCompound(data, off);
			if (root == null || !root.contains(POLYMER_KEY)) {
				continue;
			}
			CompoundTag stack = root.getCompoundOrEmpty(POLYMER_KEY);
			String id = stack.getStringOr("id", "");
			Item item = item(id);
			if (item == null) {
				continue;
			}
			int amount = Math.clamp(stack.getIntOr("count", count <= 0 ? 1 : count), 1, 64);
			ItemStack result = new ItemStack(item, amount);
			CompoundTag components = stack.getCompoundOrEmpty("components");
			applyComponents(result, components);
			return result;
		}
		return null;
	}

	private static void applyComponents(ItemStack stack, CompoundTag components) {
		if (components == null || components.isEmpty()) {
			return;
		}
		try {
			DataComponentPatch patch = DataComponentPatch.CODEC.parse(NbtOps.INSTANCE, components).getOrThrow();
			stack.applyComponents(patch);
			return;
		} catch (Throwable ignored) {
			// A component the local version no longer knows about must not cost us the whole item;
			// fall back to the two components that actually matter for the model and the tooltip.
		}
		takeComponent(stack, components, "minecraft:custom_model_data",
			net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA);
		takeComponent(stack, components, "minecraft:item_name",
			net.minecraft.core.component.DataComponents.ITEM_NAME);
	}

	private static <T> void takeComponent(ItemStack stack, CompoundTag components, String key,
			net.minecraft.core.component.DataComponentType<T> type) {
		if (!components.contains(key)) {
			return;
		}
		try {
			type.codec().parse(NbtOps.INSTANCE, components.get(key))
				.resultOrPartial(err -> OrQol.LOGGER.debug("[ORQoL] could not read {}: {}", key, err))
				.ifPresent(value -> stack.set(type, value));
		} catch (Throwable t) {
			OrQol.LOGGER.debug("[ORQoL] could not read {}: {}", key, t.toString());
		}
	}

	private static CompoundTag readCompound(byte[] data, int off) {
		byte[] slice = new byte[data.length - off];
		System.arraycopy(data, off, slice, 0, slice.length);
		net.minecraft.network.FriendlyByteBuf buf =
			new net.minecraft.network.FriendlyByteBuf(Unpooled.wrappedBuffer(slice));
		try {
			return buf.readNbt();
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static ItemStack fromVanilla(byte[] data, int from, net.minecraft.core.RegistryAccess registries) {
		if (from >= data.length) {
			return ItemStack.EMPTY;
		}
		byte[] slice = new byte[data.length - from];
		System.arraycopy(data, from, slice, 0, slice.length);
		try {
			RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(slice),
				registries);
			return ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
		} catch (Throwable first) {
			try {
				RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(slice),
					registries);
				return ItemStack.STREAM_CODEC.decode(buf);
			} catch (Throwable ignored) {
				return ItemStack.EMPTY;
			}
		}
	}

	private static Item item(String id) {
		if (id == null || id.isBlank()) {
			return null;
		}
		try {
			return BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).orElse(null);
		} catch (Throwable t) {
			return null;
		}
	}
}
