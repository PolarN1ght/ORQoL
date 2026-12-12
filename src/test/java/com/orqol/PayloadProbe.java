package com.orqol;

import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Decodes a captured {@code originrealms:enhanced} payload with the real 26.3 codecs, so a protocol
 * mismatch can be diagnosed offline instead of from a live session. Run with {@code gradle payloadTest}.
 */
public final class PayloadProbe {
	public static void main(String[] args) throws Exception {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();

		Path hexFile = Path.of("docs", "payload-864.hex");
		byte[] data = hexToBytes(Files.readString(hexFile).trim());
		System.out.println("payload " + data.length + " bytes");

		FriendlyByteBuf probe = new FriendlyByteBuf(Unpooled.wrappedBuffer(data));
		int packetId = probe.readUnsignedShort();
		int entityId = probe.readVarInt();
		int itemOffset = probe.readerIndex();
		System.out.println("packet id " + packetId + ", entity " + entityId + ", item bytes from " + itemOffset);

		for (var type : new DataComponentType<?>[] {
			DataComponents.CUSTOM_DATA, DataComponents.ITEM_NAME, DataComponents.LORE,
			DataComponents.CUSTOM_MODEL_DATA, DataComponents.ENCHANTMENTS,
			DataComponents.FIREWORK_EXPLOSION, DataComponents.TOOLTIP_DISPLAY,
			DataComponents.MAX_DAMAGE, DataComponents.DAMAGE, DataComponents.RARITY
		}) {
			System.out.println("  component id " + BuiltInRegistries.DATA_COMPONENT_TYPE.getId(type) + " = "
				+ BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type));
		}
		System.out.println("  item id " + BuiltInRegistries.ITEM.getId(net.minecraft.world.item.Items.FIREWORK_STAR)
			+ " = minecraft:firework_star");
		for (int id : new int[] { 1244, 1245, 1243 }) {
			System.out.println("  client item id " + id + " = " + BuiltInRegistries.ITEM.byId(id));
		}
		System.out.println("  total items registered: " + BuiltInRegistries.ITEM.size());

		byte[] itemBytes = java.util.Arrays.copyOfRange(data, itemOffset, data.length);
		RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(itemBytes),
			net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
		try {
			ItemStack stack = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
			System.out.println("decoded: " + BuiltInRegistries.ITEM.getKey(stack.getItem()) + " x" + stack.getCount()
				+ " consumed " + buf.readerIndex() + "/" + itemBytes.length);
			System.out.println("components: " + stack.getComponents());
		} catch (Throwable t) {
			System.out.println("decode failed at byte " + buf.readerIndex() + "/" + itemBytes.length + ": " + t);
			for (StackTraceElement e : t.getStackTrace()) {
				if (e.getClassName().startsWith("net.minecraft")) {
					System.out.println("    at " + e);
				}
			}
		}

		// Second attempt: keep the server's item id out of the way (its registry differs from ours)
		// and check whether the component patch alone decodes with the local codecs.
		FriendlyByteBuf plain = new FriendlyByteBuf(Unpooled.wrappedBuffer(itemBytes));
		int count = plain.readVarInt();
		int serverItem = plain.readVarInt();
		byte[] patchBytes = new byte[plain.readableBytes()];
		plain.readBytes(patchBytes);
		RegistryFriendlyByteBuf patchBuf = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(patchBytes),
			net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
		try {
			var patch = net.minecraft.core.component.DataComponentPatch.STREAM_CODEC.decode(patchBuf);
			System.out.println("patch-only decode ok: count=" + count + " serverItem=" + serverItem
				+ " consumed " + patchBuf.readerIndex() + "/" + patchBytes.length);
			String text = patch.toString();
			System.out.println("    " + (text.length() > 1200 ? text.substring(0, 1200) + "…" : text));
		} catch (Throwable t) {
			System.out.println("patch-only decode failed at " + patchBuf.readerIndex() + "/" + patchBytes.length
				+ ": " + t);
		}

		// Fourth attempt: Origin Realms ships Polymer stacks, whose NBT carries the real item id and
		// component map by name. Scan for that compound so the version-dependent numeric ids can be
		// bypassed entirely.
		for (int off = itemOffset; off < data.length; off++) {
			if (data[off] != 10) {
				continue;
			}
			byte[] slice = java.util.Arrays.copyOfRange(data, off, data.length);
			net.minecraft.network.FriendlyByteBuf nb = new net.minecraft.network.FriendlyByteBuf(Unpooled.wrappedBuffer(slice));
			net.minecraft.nbt.CompoundTag tag;
			try {
				tag = nb.readNbt();
			} catch (Throwable ignored) {
				continue;
			}
			if (tag == null || !tag.contains("$polymer:stack")) {
				continue;
			}
			System.out.println("polymer compound at " + off + ", consumed " + nb.readerIndex() + "/" + slice.length);
			net.minecraft.nbt.CompoundTag stack = tag.getCompoundOrEmpty("$polymer:stack");
			System.out.println("  polymer keys: " + stack.keySet());
			System.out.println("  id=" + stack.getStringOr("id", "?") + " count=" + stack.getIntOr("count", 0));
			net.minecraft.nbt.CompoundTag comps = stack.getCompoundOrEmpty("components");
			System.out.println("  components: " + comps.keySet());
			System.out.println("  custom_model_data=" + comps.get("minecraft:custom_model_data"));
			System.out.println("  item_name=" + comps.getStringOr("minecraft:item_name", "?"));
			break;
		}
		// Fifth attempt: the mod's own decoder, which prefers the embedded polymer stack.
		{
			int[] cursor = { 0 };
			int pid = com.orqol.net.OrqolPayload.readUnsignedShort(data, cursor);
			int entity = com.orqol.net.OrqolPayload.readVarInt(data, cursor);
			int count2 = com.orqol.net.OrqolPayload.readVarInt(data, cursor);
			ItemStack decoded = com.orqol.net.OrqolBackItem.decode(data, cursor[0], count2,
				net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
			System.out.println("mod decode: id=" + pid + " entity=" + entity + " count=" + count2 + " -> "
				+ (decoded.isEmpty() ? "<empty>"
					: BuiltInRegistries.ITEM.getKey(decoded.getItem()) + " x" + decoded.getCount()));
			if (!decoded.isEmpty()) {
				System.out.println("  components: " + decoded.getComponents());
			}
		}

		RegistryFriendlyByteBuf walk = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(patchBytes),
			net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
		int positive = walk.readVarInt();
		int negative = walk.readVarInt();
		System.out.println("patch walk: positive=" + positive + " negative=" + negative);
		for (int i = 0; i < positive && walk.readableBytes() > 0; i++) {
			int start = walk.readerIndex();
			int typeId = walk.readVarInt();
			DataComponentType<?> type = BuiltInRegistries.DATA_COMPONENT_TYPE.byId(typeId);
			System.out.println("  entry " + i + " at " + start + " type " + typeId + " = " + type);
			try {
				Object value = type.streamCodec().decode(walk);
				String s = String.valueOf(value);
				System.out.println("      ok -> " + (s.length() > 160 ? s.substring(0, 160) + "…" : s)
					+ " (now at " + walk.readerIndex() + ")");
			} catch (Throwable t) {
				System.out.println("      FAILED at " + walk.readerIndex() + ": " + t);
				break;
			}
		}
	}

	private static byte[] hexToBytes(String hex) {
		byte[] out = new byte[hex.length() / 2];
		for (int i = 0; i < out.length; i++) {
			out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
		}
		return out;
	}
}
