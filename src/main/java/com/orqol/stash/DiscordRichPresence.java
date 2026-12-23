package com.orqol.stash;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.orqol.OrQol;
import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

/**
 * Optional Discord Rich Presence.
 *
 * <p>This is our own implementation of Discord's local IPC protocol, not OR Stash's application:
 * the user supplies their own Discord Application ID in the config. No OR Stash server or app ID
 * is contacted.
 */
public final class DiscordRichPresence {
	private static final Gson GSON = new Gson();
	private static final Object LOCK = new Object();
	private static Worker worker;
	private static String runningAppId;
	private static volatile String currentRealm = "";
	private static long startedAt;
	private static int tickCounter;
	private static String lastSignature = "";
	private static volatile boolean dirty = true;

	private DiscordRichPresence() {
	}

	/** Called every client tick. */
	public static void tick() {
		OrqolConfig config = OrqolConfig.get();
		Minecraft minecraft = Minecraft.getInstance();
		boolean onOrigin = OrqolGate.isOriginRealms();
		boolean active = config.discordRichPresence && !config.safeMode
			&& validAppId(config.discordAppId) && onOrigin
			&& minecraft.player != null;
		if (!active) {
			// Do not carry a realm name from the previous server into the next presence session.
			if (!onOrigin && !currentRealm.isEmpty()) {
				currentRealm = "";
				dirty = true;
			}
			stop();
			return;
		}
		if (worker == null || !config.discordAppId.trim().equals(runningAppId)) {
			start(config.discordAppId.trim());
		}
		if (worker != null && (dirty || ++tickCounter >= 20)) {
			tickCounter = 0;
			dirty = false;
			pushState(minecraft);
		}
	}

	/** Called from the BossEvent#setName mixin with the server's original bar title. */
	public static void onBossBarName(Component name) {
		if (name == null) {
			return;
		}
		String text = name.getString();
		String realm = extractRealmName(text);
		if (realm != null && !realm.equals(currentRealm)) {
			currentRealm = realm;
			dirty = true;
		} else if (realm == null && (text.contains("Open World") || text.contains("Origin Isles"))) {
			if (!currentRealm.isEmpty()) {
				currentRealm = "";
				dirty = true;
			}
		}
	}

	private static void start(String appId) {
		stop();
		synchronized (LOCK) {
			Worker created = new Worker(appId);
			Thread thread = new Thread(created, "ORQoL-Discord-RPC");
			thread.setDaemon(true);
			created.thread = thread;
			worker = created;
			runningAppId = appId;
			startedAt = Instant.now().getEpochSecond();
			lastSignature = "";
			dirty = true;
			thread.start();
			OrQol.LOGGER.info("[ORQoL] Discord RPC 已启动，Application ID={}", appId);
		}
	}

	private static void stop() {
		Worker old;
		synchronized (LOCK) {
			old = worker;
			if (old == null) {
				return;
			}
			worker = null;
			runningAppId = null;
			lastSignature = "";
		}
		old.stop();
		OrQol.LOGGER.info("[ORQoL] Discord RPC 已停止");
	}

	private static void pushState(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		if (player == null || worker == null) {
			return;
		}
		OrqolConfig config = OrqolConfig.get();
		String playerName = player.getGameProfile() == null ? "Player" : player.getGameProfile().name();
		if (config.streamerMode) {
			playerName = "******";
		}
		String details = playerName + " playing on Origin Realms";
		String realm = currentRealm;
		if (config.streamerMode) {
			realm = realm.isEmpty() ? "" : "Origin Realms";
		}
		String state = realm.isEmpty() ? "🧭 Origin Realms" : "🧭 " + realm;
		String signature = details + "\n" + state;
		if (signature.equals(lastSignature)) {
			return;
		}
		lastSignature = signature;
		worker.send(new Activity(details, state, startedAt));
	}

	public static boolean validAppId(String appId) {
		if (appId == null) {
			return false;
		}
		String value = appId.trim();
		return value.matches("\\d{15,22}");
	}

	public static String status() {
		synchronized (LOCK) {
			if (worker == null) {
				return "未连接";
			}
			return worker.isConnected()
				? "运行中（已连接 Discord，Application ID=" + runningAppId + "）"
				: "运行中（等待 Discord 连接，Application ID=" + runningAppId + "）";
		}
	}

	/**
	 * The realm name is the part between OR's U+B002 badge and U+F825 terminator, with the
	 * owner/trusted/visitor markers removed.
	 */
	public static String extractRealmName(String text) {
		if (text == null) {
			return null;
		}
		int start = text.indexOf('\uB002');
		if (start < 0) {
			return null;
		}
		int end = text.indexOf('\uF825', start + 1);
		if (end < 0) {
			return null;
		}
		String raw = text.substring(start + 1, end).strip();
		raw = raw.replace("\uA45A", "").replace("\uA457", "").replace("\uA459", "");
		raw = raw.trim();
		return raw.isEmpty() ? null : raw;
	}

	record Activity(String details, String state, long start) {
	}

	private interface IPCConnection extends AutoCloseable {
		void write(int op, String data) throws IOException;

		@Override
		void close() throws IOException;

		static IPCConnection open() throws IOException {
			String os = System.getProperty("os.name", "").toLowerCase();
			return os.contains("win") ? new WindowsPipe() : new UnixSocket();
		}
	}

	private static final class WindowsPipe implements IPCConnection {
		private final RandomAccessFile pipe;

		WindowsPipe() throws IOException {
			RandomAccessFile found = null;
			for (int i = 0; i < 10 && found == null; i++) {
				try {
					found = new RandomAccessFile("\\\\.\\pipe\\discord-ipc-" + i, "rw");
				} catch (IOException ignored) {
				}
			}
			if (found == null) {
				throw new IOException("Discord IPC pipe not found");
			}
			this.pipe = found;
		}

		@Override
		public void write(int op, String data) throws IOException {
			byte[] payload = data.getBytes(StandardCharsets.UTF_8);
			ByteBuffer buffer = ByteBuffer.allocate(8 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
			buffer.putInt(op).putInt(payload.length).put(payload);
			this.pipe.write(buffer.array());
		}

		@Override
		public void close() throws IOException {
			this.pipe.close();
		}
	}

	private static final class UnixSocket implements IPCConnection {
		private final SocketChannel channel;

		UnixSocket() throws IOException {
			String[] bases = {System.getenv("XDG_RUNTIME_DIR"), System.getenv("TMPDIR"),
				System.getenv("TMP"), System.getenv("TEMP"), "/tmp"};
			SocketChannel found = null;
			for (String base : bases) {
				if (base == null) {
					continue;
				}
				for (int i = 0; i < 10 && found == null; i++) {
					Path path = Path.of(base, "discord-ipc-" + i);
					if (!Files.exists(path)) {
						continue;
					}
					SocketChannel candidate = SocketChannel.open(StandardProtocolFamily.UNIX);
					try {
						candidate.connect(UnixDomainSocketAddress.of(path));
						found = candidate;
					} catch (IOException e) {
						candidate.close();
					}
				}
				if (found != null) {
					break;
				}
			}
			if (found == null) {
				throw new IOException("Discord IPC socket not found");
			}
			this.channel = found;
		}

		@Override
		public void write(int op, String data) throws IOException {
			byte[] payload = data.getBytes(StandardCharsets.UTF_8);
			ByteBuffer buffer = ByteBuffer.allocate(8 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
			buffer.putInt(op).putInt(payload.length).put(payload);
			buffer.flip();
			while (buffer.hasRemaining()) {
				this.channel.write(buffer);
			}
		}

		@Override
		public void close() throws IOException {
			this.channel.close();
		}
	}

	private static final class Worker implements Runnable {
		private final String clientId;
		private final String handshake;
		private final ArrayBlockingQueue<Activity> queue = new ArrayBlockingQueue<>(16);
		private volatile Activity latest;
		private volatile boolean active = true;
		private volatile boolean connected;
		private Thread thread;

		Worker(String clientId) {
			this.clientId = clientId;
			JsonObject root = new JsonObject();
			root.addProperty("v", 1);
			root.addProperty("client_id", clientId);
			this.handshake = GSON.toJson(root);
		}

		void send(Activity activity) {
			this.latest = activity;
			this.queue.clear();
			this.queue.offer(activity);
		}

		void stop() {
			this.active = false;
			this.queue.clear();
			Thread current = this.thread;
			if (current != null) {
				current.interrupt();
			}
		}

		boolean isConnected() {
			return this.connected;
		}

		@Override
		public void run() {
			boolean loggedFailure = false;
			while (this.active) {
				IPCConnection connection = null;
				try {
					connection = IPCConnection.open();
					connection.write(0, this.handshake);
					this.connected = true;
					Activity initial = this.latest;
					if (initial != null) {
						connection.write(1, json(initial));
					}
					while (this.active) {
						Activity activity = this.queue.poll(1, TimeUnit.SECONDS);
						if (!this.active) {
							break;
						}
						if (activity != null) {
							connection.write(1, json(activity));
						}
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				} catch (Throwable t) {
					if (!loggedFailure) {
						loggedFailure = true;
						OrQol.LOGGER.warn("[ORQoL] Discord RPC 连接失败（Discord 未启动或 App ID 无效）：{}", t.getMessage());
					}
					if (this.active) {
						try {
							Thread.sleep(5_000L);
						} catch (InterruptedException e) {
							Thread.currentThread().interrupt();
							break;
						}
					}
				} finally {
					this.connected = false;
					if (connection != null) {
						try {
							connection.close();
						} catch (IOException ignored) {
						}
					}
				}
			}
		}

		private String json(Activity activity) {
			JsonObject root = new JsonObject();
			root.addProperty("cmd", "SET_ACTIVITY");
			JsonObject args = new JsonObject();
			args.addProperty("pid", ProcessHandle.current().pid());
			JsonObject payload = new JsonObject();
			if (activity.details() != null) {
				payload.addProperty("details", trim(activity.details()));
			}
			if (activity.state() != null) {
				payload.addProperty("state", trim(activity.state()));
			}
			JsonObject timestamps = new JsonObject();
			timestamps.addProperty("start", activity.start());
			payload.add("timestamps", timestamps);
			args.add("activity", payload);
			root.add("args", args);
			root.addProperty("nonce", Long.toString(System.currentTimeMillis()));
			return GSON.toJson(root);
		}

		private static String trim(String value) {
			return value.length() <= 128 ? value : value.substring(0, 128);
		}
	}
}
