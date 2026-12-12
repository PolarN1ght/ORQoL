package com.orqol.client;

import com.orqol.hud.RocketBootsData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.ItemBody;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Describes what a server drawn screen actually contains, written when the screen opens.
 *
 * <p>No command can be typed while a menu is open, so a "hover this slot and run /orqol slot" check
 * is impossible in practice. The screen itself is the only moment both the data and the player are
 * there, so the dump happens on open instead and lands in {@code latest.log}.
 *
 * <p>Origin Realms' social and domain menus are 26.3 dialogs: the panel is one bitmap glyph and every
 * friend row is an {@link ItemBody} holding a {@code player_head}. Printing the stack, its components
 * and the model the client resolves for it separates "the server sent no head" from "the head is
 * there but nothing is drawn".
 */
public final class DialogDump {
	/** Container screens can hold a full chest; the interesting part is the item list, not all 54. */
	private static final int MAX_CONTAINER_ITEMS = 90;

	/**
	 * 容器里的物品经常在界面打开之后才由服务端下发（Origin Realms 的领域/成员面板就是这样：
	 * 开箱那一帧槽位是空的，头颅物品晚到）。所以在打开时立刻 dump 抓不到它们，改成延时 dump。
	 */
	private static Screen pendingScreen;
	private static int pendingTicks;

	public static void scheduleDump(Screen screen) {
		if (screen instanceof AbstractContainerScreen<?> container
				&& !(container.getMenu() instanceof net.minecraft.world.inventory.InventoryMenu)) {
			pendingScreen = screen;
			pendingTicks = 20;
		}
	}

	public static void tick(Minecraft minecraft) {
		if (pendingScreen == null) {
			return;
		}
		if (--pendingTicks > 0) {
			return;
		}
		Screen screen = pendingScreen;
		pendingScreen = null;
		if (minecraft.gui.screen() != screen) {
			return;
		}
		for (String line : lines(screen)) {
			com.orqol.OrQol.LOGGER.info("[ORQoL] ui(delayed) {}", line);
		}
	}

	private DialogDump() {
	}

	/** One line per interesting fact; empty when the screen is not worth dumping. */
	public static List<String> lines(Screen screen) {
		List<String> out = new ArrayList<>();
		if (screen == null) {
			return out;
		}
		String name = screen.getClass().getName();
		if (screen instanceof DialogScreen<?> dialogScreen) {
			out.add("dialog screen=" + name);
			dialogScreenLines(out, dialogScreen);
			return out;
		}
		if (screen instanceof AbstractContainerScreen<?> container) {
			int filled = 0;
			for (var slot : container.getMenu().slots) {
				if (!slot.getItem().isEmpty()) {
					filled++;
				}
			}
			out.add("container screen=" + name + " menu="
				+ container.getMenu().getClass().getSimpleName() + " filled=" + filled
				+ "/" + container.getMenu().slots.size());
			if (container.getMenu() instanceof net.minecraft.world.inventory.InventoryMenu) {
				// The player's own inventory opens constantly; its item list is not worth a paragraph.
				return out;
			}
			int shown = 0;
			for (var slot : container.getMenu().slots) {
				ItemStack stack = slot.getItem();
				if (stack.isEmpty() || shown++ >= MAX_CONTAINER_ITEMS) {
					continue;
				}
				// Id, model number and Polymer id are what identifies a server item; the full component
				// map is thousands of characters and buries the rest of the log.
				out.add("  slot#" + slot.index + " " + RocketBootsData.describe(stack)
					+ " name=\"" + stack.getHoverName().getString() + "\" lore=" + loreText(stack)
					+ " model=" + describeModel(stack) + describeProfile(stack));
			}
			return out;
		}
		return out;
	}

	private static void dialogScreenLines(List<String> out, DialogScreen<?> screen) {
		Object raw = readField(screen, "dialog");
		if (!(raw instanceof Dialog dialog)) {
			out.add("  dialog data unreadable");
			return;
		}
		CommonDialogData common = dialog.common();
		out.add("  dialog title=\"" + common.title().getString() + "\" type="
			+ dialog.getClass().getSimpleName()
			+ " body=" + common.body().size() + " inputs=" + common.inputs().size());
		// 对话框正文/按钮的原文：NPC 对话的标题常是字形画出来的空串，真正的台词在 body 与按钮里，
		// 上面那行看不出任何文字，补译时等于没数据。这里把整份 dialog 结构（含每个 body 与按钮标签）
		// 打出来，截断到 1200 字，够抄台词又不至于刷屏。
		String rendered = String.valueOf(dialog);
		out.add("    text=" + (rendered.length() > 1200 ? rendered.substring(0, 1200) + "…" : rendered));
		int index = 0;
		for (DialogBody body : common.body()) {
			if (body instanceof ItemBody item) {
				ItemStack stack = item.item().create();
				out.add("  item[" + index + "] size=" + item.width() + "x" + item.height()
					+ " tooltip=" + item.showTooltip() + " decorations=" + item.showDecorations()
					+ " stack=" + RocketBootsData.describe(stack));
				out.add("    components=" + RocketBootsData.dump(stack));
				out.add("    model=" + describeModel(stack));
			} else {
				out.add("  body[" + index + "] " + body.getClass().getSimpleName());
			}
			index++;
		}
	}

	/**
	 * Player heads only draw a face when the profile they carry still holds the skin properties.
	 *
	 * <p>Origin Realms' realm browser puts a {@code player_head} with {@code custom_model_data=14} in
	 * every cell, which the server pack dispatches to {@code custom/ui/avatar}; the face itself is the
	 * vanilla skull renderer drawing the item's own Profile. Two cells can carry byte identical item
	 * data and still render differently, so the one field left to compare is the profile: name, id,
	 * property count and whether a {@code textures} property made it through. Dumping that is what
	 * separates "the server sent no skin for this player" from "the skin is there and still not drawn".
	 */
	public static String describeProfile(ItemStack stack) {
		net.minecraft.world.item.component.ResolvableProfile profile;
		try {
			profile = stack.get(DataComponents.PROFILE);
		} catch (Throwable t) {
			return " profile=<error " + t.getClass().getSimpleName() + ">";
		}
		if (profile == null) {
			return " profile=none";
		}
		StringBuilder builder = new StringBuilder(" profile[name=");
		builder.append(profile.name().orElse("-"));
		try {
			var gameProfile = profile.partialProfile();
			builder.append(" id=").append(gameProfile.id());
			int textures = 0;
			for (String key : gameProfile.properties().keySet()) {
				if ("textures".equals(key)) {
					textures = gameProfile.properties().get(key).size();
				}
			}
			builder.append(" props=").append(gameProfile.properties().size())
				.append(" textures=").append(textures);
		} catch (Throwable t) {
			builder.append(" <properties unreadable>");
		}
		return builder.append(']').toString();
	}

	/**
	 * 物品 lore 的纯文本（每行用 {@code |} 分隔，截断到 260 字）。
	 *
	 * <p>手势/装扮的说明、"- Left-Click to Perform" 这类提示都在 lore 里；只记组件哈希看不出原文，
	 * 补译时就只能靠猜。这里直接落原文。
	 */
	private static String loreText(ItemStack stack) {
		try {
			var lore = stack.get(DataComponents.LORE);
			if (lore == null || lore.lines().isEmpty()) {
				return "<无>";
			}
			StringBuilder builder = new StringBuilder();
			for (var line : lore.lines()) {
				if (builder.length() > 0) {
					builder.append('|');
				}
				builder.append(line == null ? "" : line.getString());
			}
			String text = builder.toString();
			return text.length() > 260 ? text.substring(0, 260) + "…" : text;
		} catch (Throwable t) {
			return "<读取失败>";
		}
	}

	/** What the client resolves for an item in a GUI slot: no model at all, or one that draws nothing. */	public static String describeModel(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return "empty";
		}
		Minecraft minecraft = Minecraft.getInstance();
		StringBuilder builder = new StringBuilder();
		builder.append("item_model=").append(stack.get(DataComponents.ITEM_MODEL));
		try {
			net.minecraft.client.renderer.item.ItemStackRenderState state =
				new net.minecraft.client.renderer.item.ItemStackRenderState();
			minecraft.getItemModelResolver().updateForNonLiving(state, stack,
				ItemDisplayContext.GUI, minecraft.player);
			builder.append(" hasModel=").append(!state.isEmpty())
				.append(" oversizedInGui=").append(state.isOversizedInGui())
				.append(" box=").append(state.getModelBoundingBox());
		} catch (Throwable t) {
			builder.append(" resolveFailed=").append(t);
		}
		return builder.toString();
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
