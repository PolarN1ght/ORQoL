package com.orqol;

import com.orqol.net.OrState;
import com.orqol.net.OrqolPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;

/** Headless checks for the Origin Realms enhanced payload framing; run with {@code gradle protocolTest}. */
public final class ProtocolSelfTest {
	private static int failures;

	public static void main(String[] args) {
		expect("handshake framing", parseLogin(0, 5), OrqolPayload.Handshake.class);
		expectEquals("handshake version", ((OrqolPayload.Handshake) parseLogin(0, 5)).version(), 5);
		expectEquals("unknown id kept", ((OrqolPayload.Unknown) parseLogin(7, 0)).id(), 7);
		expectEquals("channel", OrqolPayload.CHANNEL.toString(), "originrealms:enhanced");

		OrState.addNameLine(7, Component.literal("name"));
		OrState.addNameLine(7, Component.literal("chat"));
		OrState.setNameLine(7, 1, Component.literal("updated"));
		OrState.setNameOffset(7, 0.5);
		expectEquals("name tag line count", OrState.nameLines(7).size(), 2);
		expectEquals("name tag line update", OrState.nameLines(7).get(1).getString(), "updated");
		expectEquals("name tag offset", OrState.nameOffset(7, -1.0), 0.5);
		OrState.removeEntity(7);
		expectTrue("name tag lines cleared on unload", OrState.nameLines(7) == null);
		expectEquals("name tag offset cleared on unload", OrState.nameOffset(7, -1.0), -1.0);

		var cfg = new com.orqol.config.OrqolConfig();
		OrState.setLocation("Origin Isles");
		expectTrue("opt-in only", !cfg.skipDisplayShadows());
		cfg.skipCityDisplayShadows = true;
		for (String landmark : new String[]{"Origin Isles", "Founders Fountain", "Marketplace",
				"Air Balloon Platform", "Cosmo's Cosmetics", "Fabrick Furniture", "Badger's Cabin"}) {
			OrState.setLocation(landmark);
			expectTrue("skip shadows in " + landmark, cfg.skipDisplayShadows() && !cfg.mainCityPerformanceMode);
		}
		for (String other : new String[]{"Alex's Realm", "Origin Isles's Realm", "Open World Red",
				"Krampus Trap", "", null}) {
			OrState.setLocation("Origin Isles");
			OrState.setLocation(other);
			expectTrue("restore shadows in " + other, !cfg.skipDisplayShadows());
		}
		OrState.setLocation("Founders Fountain");
		OrState.clear();
		expectTrue("disconnect resets city", !cfg.skipDisplayShadows() && OrState.location() == null);
		cfg.mainCityPerformanceMode = true;
		expectTrue("original performance mode independent", cfg.skipDisplayShadows());

		if (failures > 0) {
			System.out.println("FAILED: " + failures + " check(s)");
			System.exit(1);
		}
		System.out.println("all protocol checks passed");
	}

	private static void expectTrue(String name, boolean value) {
		if (value) {
			System.out.println("ok   " + name);
		} else {
			failures++;
			System.out.println("FAIL " + name);
		}
	}

	private static OrqolPayload.Message parseLogin(int packetId, int version) {
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
		buf.writeShort(packetId);
		if (packetId == 0) {
			buf.writeVarInt(version);
		}
		return OrqolPayload.readLogin(buf);
	}

	private static void expect(String name, Object actual, Class<?> expected) {
		if (expected.isInstance(actual)) {
			System.out.println("ok   " + name);
		} else {
			failures++;
			System.out.println("FAIL " + name + ": " + actual);
		}
	}

	private static void expectEquals(String name, Object actual, Object expected) {
		if (expected.equals(actual)) {
			System.out.println("ok   " + name);
		} else {
			failures++;
			System.out.println("FAIL " + name + ": expected " + expected + ", got " + actual);
		}
	}
}
