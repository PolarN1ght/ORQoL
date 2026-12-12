package com.orqol.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

import java.util.Set;
import java.util.stream.Collectors;

/** Headless check of the {@code /orqol} command tree; run with {@code gradle commandTest}. */
public final class CommandSelfTest {
	private static int failures;

	public static void main(String[] args) {
		CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
		dispatcher.register(OrqolCommand.build());

		CommandNode<FabricClientCommandSource> root = dispatcher.getRoot().getChild("orqol");
		expect("root registered", root != null);
		if (root == null) {
			finish();
			return;
		}
		expect("root runs", root.getCommand() != null);
		expectChildren("root", root, "info", "hud", "debug", "backswag", "macro");
		expectReleaseHidesDiagnostics();

		CommandNode<FabricClientCommandSource> macro = root.getChild("macro");
		expect("macro exists", macro != null);
		expectChildren("macro", macro, "list", "on", "off", "set");
		CommandNode<FabricClientCommandSource> macroSet = macro.getChild("set");
		expect("macro set exists", macroSet != null);
		expect("macro set takes a name", macroSet.getChild("name") != null);
		expect("macro set name takes a command", macroSet.getChild("name").getChild("command") != null);

		CommandNode<FabricClientCommandSource> hud = root.getChild("hud");
		expect("hud exists", hud != null);
		if (hud != null) {
			expect("hud runs", hud.getCommand() != null);
			expectChildren("hud", hud, "on", "off", "reset", "offset", "preview");
			CommandNode<FabricClientCommandSource> offset = hud.getChild("offset");
			expect("offset exists", offset != null);
			if (offset != null) {
				CommandNode<FabricClientCommandSource> rows = offset.getChild("rows");
				expect("rows argument", rows != null);
				if (rows != null) {
					expect("rows needs pixels", rows.getCommand() == null && rows.getChild("pixels") != null);
				}
			}
		}

		CommandNode<FabricClientCommandSource> interact = root.getChild("interact");
		expect("interact exists", interact != null);
		if (interact != null) {
			expect("interact runs", interact.getCommand() != null);
			expectChildren("interact", interact, "on", "off", "sneak", "instant", "fast", "smooth");
			CommandNode<FabricClientCommandSource> sneak = interact.getChild("sneak");
			if (sneak != null) {
				expectChildren("interact sneak", sneak, "on", "off");
			}
		}

		finish();
	}

	private static void expectChildren(String name, CommandNode<FabricClientCommandSource> node, String... expected) {
		Set<String> actual = node.getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet());
		for (String child : expected) {
			expect(name + " contains " + child, actual.contains(child));
		}
	}

	/**
	 * The build handed to other people must not register the diagnostic commands.
	 *
	 * <p>They are not merely hidden: the nodes are absent, so tab completion does not offer them and
	 * a typo cannot switch the UI dump on. The system property is what the release jar carries in
	 * orqol-build.properties.
	 */
	private static void expectReleaseHidesDiagnostics() {
		String property = System.getProperty("orqol.release");
		System.setProperty("orqol.release", "true");
		try {
			CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
			dispatcher.register(OrqolCommand.build());
			CommandNode<FabricClientCommandSource> root = dispatcher.getRoot().getChild("orqol");
			expect("release still registers the command", root != null);
			if (root == null) {
				return;
			}
			Set<String> children = root.getChildren().stream()
				.map(CommandNode::getName).collect(Collectors.toSet());
			for (String debug : new String[]{"debug", "look", "watch", "held", "tooltip", "uidebug",
					"blockstates", "scan"}) {
		// backswag 预览是排障手段，正式版保留（6.3.0）。
				expect("release hides " + debug, !children.contains(debug));
			}
			for (String kept : new String[]{"info", "hud", "macro", "cull", "interact", "tint", "lang",
					"protect", "music"}) {
				expect("release keeps " + kept, children.contains(kept));
			}
			CommandNode<FabricClientCommandSource> hud = root.getChild("hud");
			expect("release keeps hud on/off", hud != null && hud.getChild("on") != null
				&& hud.getChild("off") != null);
			expect("release hides hud offset", hud != null && hud.getChild("offset") == null);
			CommandNode<FabricClientCommandSource> lang = root.getChild("lang");
			expect("release keeps lang reload", lang != null && lang.getChild("reload") != null);
			expect("release hides lang dump", lang != null && lang.getChild("dump") == null);
			expect("release hides lang harvest", lang != null && lang.getChild("harvest") == null);
			// Learning custom block looks is automatic, but the player has to be able to see what has
			// been learned without a diagnostic command.
			CommandNode<FabricClientCommandSource> interact = root.getChild("interact");
			expect("release keeps interact learned",
				interact != null && interact.getChild("learned") != null);
			CommandNode<FabricClientCommandSource> music = root.getChild("music");
			expect("release keeps music import",
				music != null && music.getChild("import") != null
					&& music.getChild("import").getChild("file") != null);
			expect("release keeps music auto",
				music != null && music.getChild("import") != null
					&& music.getChild("import").getChild("file") != null
					&& music.getChild("import").getChild("file").getChild("auto") != null);
			expect("release keeps music tracks",
				music != null && music.getChild("tracks") != null
					&& music.getChild("tracks").getChild("file") != null);
			expect("release keeps music stop", music != null && music.getChild("stop") != null);
			expect("release keeps music verify", music != null && music.getChild("verify") != null);
			expect("release keeps music resume", music != null && music.getChild("resume") != null);
		} finally {
			if (property == null) {
				System.clearProperty("orqol.release");
			} else {
				System.setProperty("orqol.release", property);
			}
		}
	}

	private static void expect(String name, boolean condition) {
		if (condition) {
			System.out.println("ok   " + name);
		} else {
			failures++;
			System.out.println("FAIL " + name);
		}
	}

	private static void finish() {
		if (failures > 0) {
			System.out.println("FAILED: " + failures + " check(s)");
			System.exit(1);
		}
		System.out.println("all command checks passed");
	}
}
