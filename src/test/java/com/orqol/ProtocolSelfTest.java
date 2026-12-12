package com.orqol;

import com.orqol.net.OrqolPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

/** Headless checks for the Origin Realms enhanced payload framing; run with {@code gradle protocolTest}. */
public final class ProtocolSelfTest {
	private static int failures;

	public static void main(String[] args) {
		expect("handshake framing", parseLogin(0, 5), OrqolPayload.Handshake.class);
		expectEquals("handshake version", ((OrqolPayload.Handshake) parseLogin(0, 5)).version(), 5);
		expectEquals("unknown id kept", ((OrqolPayload.Unknown) parseLogin(7, 0)).id(), 7);
		expectEquals("channel", OrqolPayload.CHANNEL.toString(), "originrealms:enhanced");

		if (failures > 0) {
			System.out.println("FAILED: " + failures + " check(s)");
			System.exit(1);
		}
		System.out.println("all protocol checks passed");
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
