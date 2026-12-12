package com.orqol.music;

import com.orqol.client.DialogDump;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.ButtonListDialog;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.SimpleDialog;
import net.minecraft.server.dialog.action.Action;
import net.minecraft.server.dialog.action.CustomAll;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.ItemBody;
import net.minecraft.server.dialog.body.PlainMessage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Development probe for the Origin Realms music sheet composer.
 *
 * <p>The composer is a server dialog: the staff, the instrument tabs and every cell are text runs
 * whose style carries a {@code ClickEvent.Custom}. This class writes the whole dialog tree, every
 * clickable run and every outgoing custom click action to {@code logs/orqol-music.txt}. It exists to
 * learn the server's action ids/payloads once; it is not part of the player-facing feature.
 */
public final class MusicProbe {
	private static final Path DUMP = Path.of("logs", "orqol-music.txt");

	private MusicProbe() {
	}

	public static void onScreen(Screen screen) {
		if (screen == null) {
			return;
		}
		StringBuilder out = new StringBuilder(1 << 16);
		out.append("\n===== ").append(java.time.LocalTime.now()).append(" screen ")
			.append(screen.getClass().getName()).append(" =====\n");
		if (!(screen instanceof DialogScreen<?> dialogScreen)) {
			write(new StringBuilder("screen ").append(screen.getClass().getName()).append('\n'));
			return;
		}
		Object raw = readField(dialogScreen, "dialog");
		if (!(raw instanceof Dialog dialog)) {
			out.append("dialog field unreadable\n");
			write(out);
			return;
		}
		out.append("dialog=").append(dialog.getClass().getName()).append('\n');
		CommonDialogData common = dialog.common();
		out.append("title=\"").append(escape(common.title().getString())).append("\" external=")
			.append(common.externalTitle().map(c -> escape(c.getString())).orElse("-"))
			.append(" body=").append(common.body().size())
			.append(" inputs=").append(common.inputs().size())
			.append(" after=").append(common.afterAction()).append('\n');

		int index = 0;
		for (DialogBody body : common.body()) {
			if (body instanceof PlainMessage message) {
				out.append("-- body[").append(index).append("] plain width=")
					.append(message.width()).append('\n');
				component(out, "  ", message.contents(), Style.EMPTY);
			} else if (body instanceof ItemBody item) {
				out.append("-- body[").append(index).append("] item ")
					.append(item.width()).append('x').append(item.height())
					.append(" stack=").append(DialogDump.describeModel(item.item().create())).append('\n');
			} else {
				out.append("-- body[").append(index).append("] ").append(body.getClass().getName()).append('\n');
			}
			index++;
		}

		index = 0;
		for (Input input : common.inputs()) {
			out.append("-- input[").append(index).append("] key=").append(input.key())
				.append(" control=").append(input.control().getClass().getSimpleName())
				.append(" ").append(input.control()).append('\n');
			index++;
		}

		if (dialog instanceof ButtonListDialog list) {
			out.append("-- button list columns=").append(list.columns())
				.append(" exit=").append(list.exitAction().map(MusicProbe::button).orElse("-")).append('\n');
			if (dialog instanceof net.minecraft.server.dialog.MultiActionDialog multi) {
				index = 0;
				for (ActionButton button : multi.actions()) {
					out.append("   [").append(index++).append("] ").append(button(button)).append('\n');
				}
			}
		}
		if (dialog instanceof SimpleDialog simple) {
			index = 0;
			for (ActionButton button : simple.mainActions()) {
				out.append("-- main[").append(index++).append("] ").append(button(button)).append('\n');
			}
		}

		out.append("-- raw dialog --\n").append(dialog).append('\n');
		write(out);
	}

	public static void onSend(Packet<?> packet) {
		String line = null;
		if (packet instanceof ServerboundCustomClickActionPacket custom) {
			line = "[custom-click] id=" + custom.id() + " payload="
				+ custom.payload().map(Tag::toString).orElse("-");
		} else if (packet instanceof ServerboundContainerClickPacket click) {
			line = "[container-click] slot=" + click.slotNum() + " button=" + click.buttonNum()
				+ " type=" + click.containerInput() + " state=" + click.stateId()
				+ " changed=" + click.changedSlots();
		}
		if (line == null) {
			return;
		}
		try {
			Files.writeString(DUMP, line + "\n", StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException ignored) {
			// A probe must never break the game.
		}
	}

	private static String button(ActionButton button) {
		StringBuilder out = new StringBuilder();
		out.append("label=\"").append(escape(button.button().label().getString())).append("\"")
			.append(" width=").append(button.button().width())
			.append(" tooltip=").append(button.button().tooltip()
				.map(c -> "\"" + escape(c.getString()) + "\"").orElse("-"));
		out.append(" action=");
		if (button.action().isEmpty()) {
			out.append("-");
		} else {
			Action action = button.action().get();
			if (action instanceof CustomAll custom) {
				out.append("custom id=").append(custom.id()).append(" additions=")
					.append(custom.additions().map(Tag::toString).orElse("-"));
			} else if (action instanceof StaticAction staticAction) {
				out.append("static ").append(describe(staticAction.value()));
			} else {
				out.append(action.getClass().getName()).append(' ').append(action);
			}
		}
		return out.toString();
	}

	private static void component(StringBuilder out, String indent, Component component, Style inherited) {
		Style style = component.getStyle().applyTo(inherited);
		String text = component.getString();
		out.append(indent).append("text=\"").append(escape(text)).append("\"")
			.append(" n=").append(text.length())
			.append(" font=").append(style.getFont())
			.append(" click=").append(describe(style.getClickEvent()))
			.append(" hover=").append(describe(style.getHoverEvent()))
			.append('\n');
		for (Component child : component.getSiblings()) {
			component(out, indent + "  ", child, style);
		}
	}

	private static String describe(ClickEvent event) {
		if (event == null) {
			return "-";
		}
		if (event instanceof ClickEvent.Custom custom) {
			return "custom id=" + custom.id() + " payload="
				+ custom.payload().map(Tag::toString).orElse("-");
		}
		return event.action() + ":" + event;
	}

	private static String describe(HoverEvent event) {
		return event == null ? "-" : event.action() + ":" + event;
	}

	private static void write(StringBuilder out) {
		try {
			Files.writeString(DUMP, out.toString(), StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException ignored) {
			// A probe must never break the game.
		}
	}

	private static String escape(String text) {
		StringBuilder out = new StringBuilder(text.length());
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c < 0x20 || c == '\\' || c == '"') {
				out.append(String.format("\\u%04x", (int) c));
			} else {
				out.append(c);
			}
		}
		return out.toString();
	}

	private static Object readField(Object target, String name) {
		for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
			try {
				java.lang.reflect.Field field = type.getDeclaredField(name);
				field.setAccessible(true);
				return field.get(target);
			} catch (NoSuchFieldException ignored) {
				// keep walking up
			} catch (ReflectiveOperationException e) {
				return null;
			}
		}
		return null;
	}
}
