package com.orqol.net;

import com.orqol.OrQol;
import com.orqol.api.OrqolEntity;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientLoginNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Talks the "Origin Realms Enhanced" handshake so the server starts streaming cosmetic data to us,
 * then consumes the back-item packets.
 *
 * <p>The handshake is deliberately permissive: whatever version the server offers is echoed back, so
 * that a future server-side protocol bump does not silently disable the feature. The negotiated
 * version is logged once per connection.
 */
@Environment(EnvType.CLIENT)
public final class OrqolNetworking {
	/** Protocol version the original Origins Enhanced mod understands. */
	public static final int KNOWN_PROTOCOL_VERSION = 5;
	/** Upper bound for the "entity not spawned yet" queue, so a hostile server cannot grow it forever. */
	private static final int MAX_PENDING = 512;

	private static final Map<Integer, ItemStack> PENDING = new ConcurrentHashMap<>();
	private static final java.util.Map<Integer, Integer> UNKNOWN_IDS = new ConcurrentHashMap<>();
	private static final java.util.concurrent.atomic.AtomicInteger BACK_ITEMS =
		new java.util.concurrent.atomic.AtomicInteger();
	private static volatile boolean handshakeComplete;
	private static int backItemLogBudget = 5;

	private OrqolNetworking() {
	}

	/** 名牌协议日志：主城每 tick 都有偏移消息，只有 uiProbe 打开时才写，避免刷盘。 */
	private static void nameTagLog(String pattern, Object... args) {
		if (com.orqol.config.OrqolConfig.get() == null
				|| !com.orqol.config.OrqolConfig.get().uiProbe) {
			return;
		}
		OrQol.LOGGER.info("[ORQoL] " + pattern, args);
	}

	public static void register() {
		// 数据通道**永远注册**：背饰（back item）、名牌行、位置等都在这个通道里。
		// 曾经把整段 register() 用 enhancedHandshake 开关挡掉，导致开关一关连**接收端**都没有，
		// 服务器发来的 SetBackItem 全部被丢弃、背饰贴背直接消失（6.0.3 引入的回归）。
		// 现在开关只控制「是否回复登录握手」，接收端始终在位。
		PayloadTypeRegistry.clientboundPlay().register(OrqolPayload.TYPE, OrqolPayload.CODEC);

		ClientPlayNetworking.registerGlobalReceiver(OrqolPayload.TYPE, (payload, context) -> handle(payload.message()));

		// 握手恒定进行：它只负责让服务端开始下发外观/背饰数据。
		// 曾经的 enhancedHandshake 开关（为排查粒子而加）会把这里关掉，导致背饰包一个都收不到；
		// 粒子问题后来查明是浮空字字体缺失，与本开关无关，故取消该开关对握手的拦截。

		ClientLoginNetworking.registerGlobalReceiver(OrqolPayload.CHANNEL, (client, handler, buf, listenerAdder) -> {
			OrqolPayload.Message message = OrqolPayload.readLogin(buf);
			if (message instanceof OrqolPayload.Handshake handshake) {
				handshakeComplete = true;
				OrQol.LOGGER.info("[ORQoL] Origin Realms enhanced handshake offered: server v{} (known v{})",
					handshake.version(), KNOWN_PROTOCOL_VERSION);
				FriendlyByteBuf response = new FriendlyByteBuf(Unpooled.buffer());
				response.writeShort(0);
				response.writeVarInt(handshake.version());
				return CompletableFuture.completedFuture(response);
			}
			OrQol.LOGGER.info("[ORQoL] unexpected login payload on {}: {}", OrqolPayload.CHANNEL, message);
			return CompletableFuture.completedFuture(null);
		});

		// Back items often arrive before the entity exists on the client; apply them on spawn.
		ClientEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			ItemStack pending = PENDING.remove(entity.getId());
			if (pending != null && entity instanceof OrqolEntity holder) {
				holder.orqol$setBackItem(pending.isEmpty() ? null : pending);
			}
		});

		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			handshakeComplete = false;
			PENDING.clear();
			UNKNOWN_IDS.clear();
			com.orqol.net.OrState.clear();
			BACK_ITEMS.set(0);
			backItemLogBudget = 5;
			// 离线前把这局看到的新文本落盘：harvest 只在内存里累积，不落盘的话
			// 下次补译读到的还是上一次导出的旧文件，新对话台词会整个漏掉。
			Thread.ofVirtual().name("orqol-harvest-dump").start(com.orqol.lang.Lang::dumpHarvest);
		});
	}

	public static boolean isHandshakeComplete() {
		return handshakeComplete;
	}

	public static int pendingCount() {
		return PENDING.size();
	}

	/** How many SetBackItem packets arrived this session; proves the server is streaming cosmetics. */
	public static int backItemCount() {
		return BACK_ITEMS.get();
	}

	/** Summary of packet ids we do not understand yet, e.g. {@code "6x12, 7x3"}. */
	public static String unknownIdSummary() {
		if (UNKNOWN_IDS.isEmpty()) {
			return "";
		}
		return UNKNOWN_IDS.entrySet().stream()
			.sorted(java.util.Map.Entry.comparingByKey())
			.map(e -> e.getKey() + "x" + e.getValue())
			.collect(java.util.stream.Collectors.joining(", "));
	}

	private static void handle(OrqolPayload.Message message) {
		if (message instanceof OrqolPayload.Handshake handshake) {
			handshakeComplete = true;
			OrQol.LOGGER.info("[ORQoL] enhanced handshake over play channel: v{}", handshake.version());
			return;
		}
		if (message instanceof OrqolPayload.SetBackItem packet) {
			BACK_ITEMS.incrementAndGet();
			Minecraft minecraft = Minecraft.getInstance();
			ClientLevel level = minecraft.level;
			ItemStack stack = packet.stack();
			boolean empty = stack == null || stack.isEmpty();
			Entity entity = level == null ? null : level.getEntity(packet.entityId());
			if (entity instanceof OrqolEntity holder) {
				holder.orqol$setBackItem(empty ? null : stack);
				if (backItemLogBudget > 0) {
					backItemLogBudget--;
					OrQol.LOGGER.info("[ORQoL] back item for entity {} -> {}", packet.entityId(),
						empty ? "<none>" : stack.getItem() + " x" + stack.getCount());
				}
			} else if (PENDING.size() < MAX_PENDING) {
				PENDING.put(packet.entityId(), empty ? ItemStack.EMPTY : stack);
				OrQol.LOGGER.debug("[ORQoL] queued back item for not-yet-spawned entity {}", packet.entityId());
			}
			return;
		}
		if (message instanceof OrqolPayload.Location location) {
			com.orqol.net.OrState.setLocation(location.location());
			OrQol.LOGGER.info("[ORQoL] 位置更新：{}", location.location() == null ? "<无>" : location.location());
			return;
		}
		if (message instanceof OrqolPayload.NameTagLine line) {
			switch (line.action()) {
				case 0 -> {
					com.orqol.net.OrState.addNameLine(line.entityId(), line.text());
					nameTagLog("名牌[{}] 新增：{}", line.entityId(), line.text().getString());
				}
				case 1 -> {
					com.orqol.net.OrState.setNameLine(line.entityId(), line.index(), line.text());
					nameTagLog("名牌[{}] 更新#{}：{}", line.entityId(), line.index(),
						line.text().getString());
				}
				case 2 -> {
					com.orqol.net.OrState.removeNameLine(line.entityId(), line.index());
					nameTagLog("名牌[{}] 删除#{}", line.entityId(), line.index());
				}
				default -> { }
			}
			return;
		}
		if (message instanceof OrqolPayload.NameTagOffset offset) {
			com.orqol.net.OrState.setNameOffset(offset.entityId(), offset.offset());
			// 偏移是浮动名牌的动画数据，主城每 tick 都来：只在 uiProbe 打开时记录，
			// 否则等于每帧往磁盘写一行（实测一分钟几千行）。
			nameTagLog("名牌[{}] 偏移 {}", offset.entityId(), offset.offset());
			return;
		}
		if (message instanceof OrqolPayload.Unknown unknown) {
			UNKNOWN_IDS.merge(unknown.id(), 1, Integer::sum);
			OrQol.LOGGER.debug("[ORQoL] ignoring packet id {}", unknown.id());
		}
	}
}
