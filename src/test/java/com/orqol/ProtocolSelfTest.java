package com.orqol;

import com.orqol.client.CityDisplayMode;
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
		expectTrue("city options default off", !cfg.mainCityPerformanceMode && !cfg.skipCityDisplayShadows);
		expectTrue("city reuse default on", cfg.cityDisplayReuse);
		for (boolean performance : new boolean[]{false, true}) {
			for (boolean shadowsOnly : new boolean[]{false, true}) {
				cfg.mainCityPerformanceMode = performance;
				cfg.skipCityDisplayShadows = shadowsOnly;
				String options = " performance=" + performance + " shadowsOnly=" + shadowsOnly;
				var mode = CityDisplayMode.selected(cfg);
				expectEquals("legacy city display mode" + options, mode, performance ? CityDisplayMode.SHORT_RANGE
					: shadowsOnly ? CityDisplayMode.NO_SHADOWS : CityDisplayMode.ORIGINAL);
				expectTrue("reading city mode preserves both keys" + options,
					cfg.mainCityPerformanceMode == performance && cfg.skipCityDisplayShadows == shadowsOnly);
				for (String landmark : new String[]{"Origin Isles", "Founders Fountain", "Marketplace",
						"Air Balloon Platform", "Cosmo's Cosmetics", "Fabrick Furniture", "Badger's Cabin"}) {
					OrState.setLocation(landmark);
					expectTrue("city " + landmark + options, cfg.mainCityPerformanceActive() == performance
						&& cfg.skipDisplayShadows() == (performance || shadowsOnly));
				}
				for (String other : new String[]{"Alex's Realm", "Origin Isles's Realm", "Open World Red",
						"Krampus Trap", "Unknown", "", null}) {
					OrState.setLocation("Origin Isles");
					OrState.setLocation(other);
					expectTrue("leave for " + other + options, !cfg.mainCityPerformanceActive() && !cfg.skipDisplayShadows());
				}
				OrState.setLocation("Founders Fountain");
				expectTrue("return to city" + options, cfg.mainCityPerformanceActive() == performance
					&& cfg.skipDisplayShadows() == (performance || shadowsOnly));
				OrState.clear();
				expectTrue("disconnect resets city" + options, !cfg.mainCityPerformanceActive()
					&& !cfg.skipDisplayShadows() && OrState.location() == null);
			}
		}
		cfg.mainCityPerformanceMode = cfg.skipCityDisplayShadows = false;
		cfg.itemDisplayViewRangeScale = 0.625;
		cfg.cityDisplayReuse = false;
		for (var next : new CityDisplayMode[]{CityDisplayMode.NO_SHADOWS, CityDisplayMode.SHORT_RANGE, CityDisplayMode.ORIGINAL}) {
			CityDisplayMode.advance(cfg);
			expectEquals("next city display mode " + next, CityDisplayMode.selected(cfg), next);
			OrState.setLocation("Origin Isles");
			expectTrue("mode range and shadows " + next, cfg.mainCityPerformanceActive() == (next == CityDisplayMode.SHORT_RANGE)
				&& cfg.skipDisplayShadows() == (next != CityDisplayMode.ORIGINAL));
			OrState.clear();
			expectTrue("leave preserves independent settings " + next, !cfg.mainCityPerformanceActive()
				&& !cfg.skipDisplayShadows() && cfg.itemDisplayViewRangeScale == 0.625 && !cfg.cityDisplayReuse);
		}
		var bar = java.util.UUID.randomUUID();
		var other = java.util.UUID.randomUUID();
		OrState.LOCATION_BAR.updateName(bar, Component.literal("\uB002 Origin Isles\uF825"));
		expectTrue("HUD alone cannot enable city rendering", !cfg.mainCityPerformanceActive() && !cfg.skipDisplayShadows());
		var red = Component.literal("\uA201\uB002 Open World Red\uF825\uF822\uB001 12:26 AM\uF825");
		OrState.LOCATION_BAR.add(bar, red, 1, null, null, false, false, false);
		expectEquals("initial boss location", cfg.quickHomeLabel(), "OR1");
		expectTrue("red scroll", cfg.scrollQuickHome(1) && cfg.scrollQuickHome(1));
		OrState.LOCATION_BAR.updateName(other, Component.literal("Open World Yellow"));
		OrState.LOCATION_BAR.remove(other);
		expectEquals("unrelated boss ignored", cfg.quickHomeLabel(), "OR3");
		OrState.LOCATION_BAR.updateName(bar, Component.literal("\uB002 Alex's ").append("Realm \uA459\uF825"));
		expectEquals("boss location updated", cfg.quickHomeLabel(), "H1");
		cfg.scrollQuickHome(1);
		OrState.setLocation("Open World Yellow");
		expectEquals("enhanced location takes priority", cfg.quickHomeLabel(), "OY1");
		expectTrue("no change at minimum", !cfg.scrollQuickHome(-1));
		OrState.setLocation("Open World Red");
		expectEquals("red number shared between bar and enhanced", cfg.quickHomeLabel(), "OR3");
		OrState.setLocation("Bob's Realm §f\uA45A");
		expectEquals("realms share H", cfg.quickHomeLabel(), "H2");
		OrState.setLocation("Marketplace");
		cfg.scrollQuickHome(1);
		OrState.setLocation("Origin Isles");
		expectEquals("landmarks share OI", cfg.quickHomeLabel(), "OI2");
		OrState.setLocation(null);
		expectEquals("level change clears both", cfg.quickHomeLabel(), "home1");
		OrState.LOCATION_BAR.updateName(bar, red);
		OrState.LOCATION_BAR.updateName(bar, Component.literal("\uB002 Open World Red"));
		expectEquals("incomplete title replaces old location", cfg.quickHomeLabel(), "home1");
		OrState.LOCATION_BAR.updateName(bar, red);
		OrState.LOCATION_BAR.remove(bar);
		expectEquals("location bar removed", cfg.quickHomeLabel(), "home1");
		OrState.LOCATION_BAR.updateName(bar, red);
		OrState.clear();
		expectEquals("disconnect clears location bar", cfg.quickHomeLabel(), "home1");
		OrState.setLocation("Red Open World");
		expectEquals("red number after reconnect", cfg.quickHomeLabel(), "OR3");
		OrState.clear();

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
