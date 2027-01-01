package com.orqol;

import com.orqol.chat.QuickHomeSlots.Notice;
import com.orqol.client.CityDisplayMode;
import com.orqol.net.OrState;
import com.orqol.net.OrqolPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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
		quickHomes();
		homeRefresh();

		if (failures > 0) {
			System.out.println("FAILED: " + failures + " check(s)");
			System.exit(1);
		}
		System.out.println("all protocol checks passed");
	}

	private static void quickHomes() {
		var cfg = new com.orqol.config.OrqolConfig();
		var homes = OrState.HOMES;
		String ok = "\uF821\uA460\uF801 ";
		String error = "\uF821\uA45C\uF801 ";
		OrState.setLocation("Yellow Open World");
		expectEquals("unsynced starts at one", cfg.quickHomeLabel(), "OY1");
		expectTrue("read completion", homes.suggestions(java.util.List.of("oy1", "OY3", "OR1", "H1", "OY20"), "home"));
		expectEquals("skip OY1 without skipping a gap", cfg.quickHomeLabel(), "OY2");
		expectTrue("ignore generic Tab results", !homes.suggestions(java.util.List.of("player", "OY02", "OY2x"), "home"));
		expectTrue("ignore empty Tab results", !homes.suggestions(java.util.List.of(), "home"));
		expectEquals("unrelated failure", homes.notice(error + "You cannot create a home here!", "home"), Notice.IGNORED);
		expectEquals("no match inside player speech", homes.notice(ok + "Alex: You have created a new home, OY2!", "home"), Notice.IGNORED);
		expectEquals("no optimistic advance", cfg.quickHomeLabel(), "OY2");
		expectEquals("created", homes.notice(ok + "You have created a new home, OY2!", "home"), Notice.TAKEN);
		expectEquals("skip existing OY3", cfg.quickHomeLabel(), "OY4");
		expectTrue("scroll onto used number", cfg.scrollQuickHome(-1));
		expectEquals("allow deletion selection", cfg.quickHomeLabel(), "OY3");
		expectEquals("duplicate", homes.notice(error + "You already have a home named OY3!", "home"), Notice.TAKEN);
		expectEquals("duplicate releases manual selection", cfg.quickHomeLabel(), "OY4");
		homes.menuEntry("OY4", "home");
		expectEquals("menu adds a home", cfg.quickHomeLabel(), "OY5");
		homes.suggestions(java.util.List.of("OR1", "H1"), "home");
		expectEquals("partial completion cannot erase confirmation", cfg.quickHomeLabel(), "OY5");
		expectEquals("delete", homes.notice(ok + "You've deleted your home, oy3!", "home"), Notice.DELETED);
		expectEquals("reuse deleted number", cfg.quickHomeLabel(), "OY3");
		OrState.setLocation("Red Open World");
		expectEquals("independent red", cfg.quickHomeLabel(), "OR2");
		OrState.setLocation("Alex's Realm");
		expectEquals("realm", cfg.quickHomeLabel(), "H2");
		OrState.setLocation(null);
		cfg.quickHomeName = " base ";
		cfg.quickHomeNumber = 10;
		homes.menuEntry("base10", cfg.quickHomeName);
		expectEquals("custom fallback wraps", cfg.quickHomeLabel(), "base1");
		for (int i = 1; i < 10; i++) homes.menuEntry("base" + i, cfg.quickHomeName);
		expectEquals("all taken keeps manual management", cfg.quickHomeLabel(), "base10");
		OrState.clear();
		OrState.setLocation("Red Open World");
		expectEquals("no ownership after disconnect", cfg.quickHomeLabel(), "OR1");
		OrState.setLocation("Yellow Open World");
		expectEquals("only wheel preference retained", cfg.quickHomeLabel(), "OY3");
		OrState.clear();
	}

	private static void homeRefresh() {
		var cfg = new com.orqol.config.OrqolConfig();
		var homes = OrState.HOMES;
		String ok = "\uF821\uA460\uF801 ";
		OrState.setLocation("Yellow Open World");
		for (int i = 1; i <= 6; i++) cfg.scrollQuickHome(1);
		homes.select(null);
		expectEquals("remembered number before sync", cfg.quickHomeLabel(), "OY7");
		homes.suggestions(List.of("oy1", "OY2", "oy3"), "home");
		homes.menuEntry("OY4", "home");
		for (int i = 5; i <= 6; i++) homes.notice(ok + "You have created a new home, OY" + i + "!", "home");
		expectEquals("six occupied across three sources", cfg.quickHomeLabel(), "OY7");

		var grid = new ArrayList<>(Collections.nCopies(15, ""));
		Collections.copy(grid, List.of("a", "b", "c", "d", "e", "home2", "home1", "f", "H1"));
		grid.set(9, null);
		expectTrue("unknown slot is not free", !homes.reconcilePage(grid, "home"));
		grid.set(9, "");
		grid.set(10, "OY3");
		expectTrue("mid-reorder not authoritative", !homes.reconcilePage(grid, "home"));
		expectTrue("full page may have a next page", !homes.reconcilePage(Collections.nCopies(15, "a"), "home"));
		var tail = new ArrayList<>(Collections.nCopies(15, ""));
		tail.set(0, "OR1");
		expectTrue("last page alone cannot replace the first", !homes.reconcilePage(tail, "home"));
		expectTrue("truncated grid not authoritative", !homes.reconcilePage(grid.subList(0, 9), "home"));
		expectEquals("partial grids retain existing homes", cfg.quickHomeLabel(), "OY7");
		grid.set(10, "");
		expectTrue("confirmed six free slots", homes.reconcilePage(grid, "home"));
		expectEquals("deleted OY1 through OY6 override saved OY7", cfg.quickHomeLabel(), "OY1");
		OrState.setLocation("Alex's Realm");
		expectEquals("realm home still present", cfg.quickHomeLabel(), "H2");
		OrState.setLocation("Yellow Open World");
		homes.snapshot(List.of("OY1", "oy3", "OY10", "OR1"), "home");
		expectEquals("lowest gap after refresh", cfg.quickHomeLabel(), "OY2");
		expectTrue("scroll to occupied number after refresh", cfg.scrollQuickHome(1));
		homes.snapshot(List.of("OY1", "OY3"), "home");
		expectEquals("manual survives refresh for deletion", cfg.quickHomeLabel(), "OY3");
		homes.select(null);
		expectEquals("close chat restores first free", cfg.quickHomeLabel(), "OY2");
		homes.notice(ok + "You've deleted your home, OY1!", "home");
		expectEquals("immediate reuse despite saved number", cfg.quickHomeLabel(), "OY1");
		homes.notice(ok + "You have created a new home, OY1!", "home");
		expectTrue("empty grid authoritative", homes.reconcilePage(Collections.nCopies(15, ""), "home"));
		expectEquals("last home removed", cfg.quickHomeLabel(), "OY1");
		OrState.clear();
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
