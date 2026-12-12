package com.orqol.net;

import com.orqol.OrQol;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.world.item.ItemStack;

import java.util.HexFormat;

/**
 * Mirrors the "Origin Realms Enhanced" custom payload channel (originrealms:enhanced).
 *
 * <p>Wire format: {@code unsigned short packetId} followed by the packet body. Packet ids that matter
 * here:
 * <ul>
 *     <li>0 (S2C) handshake - varint protocol version (currently 5)</li>
 *     <li>5 (S2C) set back item - varint entity id, varint count, then the item</li>
 * </ul>
 *
 * <p>Decoding is defensive: the whole payload is copied first, so an unexpected layout can be dumped
 * as hex instead of killing the connection, and partial reads cannot corrupt the network buffer.
 */
public final class OrqolPayload implements CustomPacketPayload {
	public static final Identifier CHANNEL = Identifier.fromNamespaceAndPath("originrealms", "enhanced");
	public static final CustomPacketPayload.Type<OrqolPayload> TYPE = new CustomPacketPayload.Type<>(CHANNEL);
	private static final HexFormat HEX = HexFormat.of();
	private static boolean dumpedUnknownLayout;
	private static int unknownLogged;

	public static final StreamCodec<RegistryFriendlyByteBuf, OrqolPayload> CODEC = new StreamCodec<>() {
		@Override
		public OrqolPayload decode(RegistryFriendlyByteBuf buf) {
			byte[] data = new byte[buf.readableBytes()];
			buf.readBytes(data);
			try {
				return new OrqolPayload(parse(data, buf.registryAccess()));
			} catch (Throwable first) {
				// Never let an unexpected payload kill the connection; dump it once for diagnosis.
				if (!dumpedUnknownLayout) {
					dumpedUnknownLayout = true;
					OrQol.LOGGER.warn("[ORQoL] could not read enhanced payload ({} bytes): {} - hex {}",
						data.length, first.toString(), HEX.formatHex(data));
				}
				return new OrqolPayload(new Unknown(-1));
			}
		}

		@Override
		public void encode(RegistryFriendlyByteBuf buf, OrqolPayload payload) {
			// The client never sends play payloads on this channel; the login response is built by hand.
			throw new UnsupportedOperationException("orqol does not send originrealms:enhanced payloads");
		}
	};

	private final Message message;

	private OrqolPayload(Message message) {
		this.message = message;
	}

	@Override
	public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}

	public Message message() {
		return message;
	}

	private static Message parse(byte[] data, RegistryAccess registries) {
		int[] cursor = { 0 };
		int id = readUnsignedShort(data, cursor);
		return switch (id) {
			case 0 -> new Handshake(readVarInt(data, cursor));
			case 5 -> {
				int entityId = readVarInt(data, cursor);
				int count = readVarInt(data, cursor);
				ItemStack stack = count <= 0 ? ItemStack.EMPTY
					: OrqolBackItem.decode(data, cursor[0], count, registries);
				yield new SetBackItem(entityId, stack);
			}
			case 1 -> {
				boolean present = data[cursor[0]++] != 0;
				yield new Location(present ? readUtf(data, cursor) : null);
			}
			case 4 -> readNameTag(data, cursor, registries);
			default -> {
				logUnknown(id, data);
				yield new Unknown(id);
			}
		};
	}

	/** Dumps the first few unrecognised packets, so a new server feature can be identified later. */
	private static void logUnknown(int id, byte[] data) {
		if (unknownLogged >= 3) {
			return;
		}
		unknownLogged++;
		OrQol.LOGGER.info("[ORQoL] unknown enhanced packet id {} ({} bytes) hex {}", id, data.length,
			HEX.formatHex(data));
	}

	/** 名牌包：varint entityId + byte action + 动作负载，Component 需要注册表上下文。 */
	private static Message readNameTag(byte[] data, int[] cursor, RegistryAccess registries) {
		RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(
			Unpooled.wrappedBuffer(data, cursor[0], data.length - cursor[0]), registries);
		try {
			int entityId = buf.readVarInt();
			int action = buf.readUnsignedByte();
			return switch (action) {
				case 0 -> new NameTagLine(entityId, 0, -1,
					ComponentSerialization.TRUSTED_STREAM_CODEC.decode(buf));
				case 1 -> new NameTagLine(entityId, 1, buf.readVarInt(),
					ComponentSerialization.TRUSTED_STREAM_CODEC.decode(buf));
				case 2 -> new NameTagLine(entityId, 2, buf.readVarInt(), null);
				case 3 -> new NameTagOffset(entityId, buf.readDouble());
				default -> new Unknown(4);
			};
		} finally {
			buf.release();
		}
	}

	private static String readUtf(byte[] data, int[] cursor) {
		int length = readVarInt(data, cursor);
		String value = new String(data, cursor[0], length, java.nio.charset.StandardCharsets.UTF_8);
		cursor[0] += length;
		return value;
	}

	/** Parses a login-phase payload (no registry access available). */
	public static Message readLogin(net.minecraft.network.FriendlyByteBuf buf) {
		int id = buf.readUnsignedShort();
		if (id == 0) {
			return new Handshake(buf.readVarInt());
		}
		return new Unknown(id);
	}

	public static int readUnsignedShort(byte[] data, int[] cursor) {
		int hi = data[cursor[0]] & 0xFF;
		int lo = data[cursor[0] + 1] & 0xFF;
		cursor[0] += 2;
		return (hi << 8) | lo;
	}

	public static int readVarInt(byte[] data, int[] cursor) {
		int value = 0;
		int shift = 0;
		while (true) {
			int b = data[cursor[0]++] & 0xFF;
			value |= (b & 0x7F) << shift;
			if ((b & 0x80) == 0) {
				return value;
			}
			shift += 7;
			if (shift > 35) {
				throw new IllegalArgumentException("varint too big");
			}
		}
	}

	public sealed interface Message permits Handshake, SetBackItem, Location, NameTagLine,
			NameTagOffset, Unknown {
	}

	/** Server tells us which protocol version it speaks. */
	public record Handshake(int version) implements Message {
	}

	/** 当前区域（Origin Realms 的位置追踪）。 */
	public record Location(String location) implements Message {
	}

	/** 名牌行增/改/删：action 0=新增 1=更新 2=删除。 */
	public record NameTagLine(int entityId, int action, int index, Component text) implements Message {
	}

	/** 名牌整体垂直偏移。 */
	public record NameTagOffset(int entityId, double offset) implements Message {
	}

	/** Server tells us which cosmetic item a given entity wears on its back. */
	public record SetBackItem(int entityId, ItemStack stack) implements Message {
	}

	public record Unknown(int id) implements Message {
	}
}
