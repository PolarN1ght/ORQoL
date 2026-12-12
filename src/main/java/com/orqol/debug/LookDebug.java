package com.orqol.debug;

import com.orqol.blocks.OrqolBlockRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.monster.cubemob.Slime;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Describes the decorations around the player, so a broke-looking model can be identified without
 * guessing.
 *
 * <p>Origin Realms builds furniture from display entities (no collision box) sitting inside invisible
 * barrier blocks, plus slime entities for interaction, so a raycast alone rarely lands on the thing
 * that is actually drawn. This therefore reports the crosshair hit <em>and</em> everything nearby.
 */
public final class LookDebug {
	private static final double RADIUS = 16.0;
	private static final int MAX_ENTITIES = 24;

	private LookDebug() {
	}

	public static List<String> describe(Minecraft client) {
		java.util.List<String> lines = new java.util.ArrayList<>();
		if (client.player == null || client.level == null) {
			lines.add("不在世界中");
			return lines;
		}
		Vec3 center = client.player.position();
		HitResult hit = client.hitResult;
		if (hit == null) {
			lines.add("准星没有对准任何东西，改为扫描周围 " + (int) RADIUS + " 格");
		} else if (hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult blockHit) {
			BlockPos pos = blockHit.getBlockPos();
			BlockState state = client.level.getBlockState(pos);
			lines.add("方块: " + state);
			OrqolBlockRegistry.find(state).ifPresentOrElse(
				custom -> lines.add("  匹配自定义方块: " + custom.name() + " (intractable=" + custom.intractable() + ")"),
				() -> lines.add("  未匹配到自定义方块清单（barrier 通常只是家具的隐形碰撞块）"));
			if (client.level.getBlockEntity(pos) != null) {
				lines.add("  方块实体: " + client.level.getBlockEntity(pos).getClass().getName());
			}
			center = Vec3.atCenterOf(pos);
		} else if (hit.getType() == HitResult.Type.ENTITY && hit instanceof EntityHitResult entityHit) {
			Entity entity = entityHit.getEntity();
			lines.add("准星实体: " + describeEntity(entity));
			center = entity.position();
		} else {
			lines.add("准星对着: " + hit.getType());
		}
		appendNearby(client, center, lines);
		return lines;
	}

	private static void appendNearby(Minecraft client, Vec3 center, java.util.List<String> lines) {
		AABB box = new AABB(center, center).inflate(RADIUS);
		// 不按类型过滤：悬停面板还没定位到来源，漏掉任何一种实体都等于白跑一趟。
		java.util.List<Entity> found = client.level.getEntities(client.player, box,
			e -> e != client.player);
		found.sort(java.util.Comparator.comparingDouble(e -> e.position().distanceTo(center)));
		lines.add("周围 " + (int) RADIUS + " 格内实体: " + found.size() + " 个（由近到远）");
		int shown = 0;
		java.util.List<String> all = new java.util.ArrayList<>();
		for (Entity entity : found) {
			java.util.List<String> one = new java.util.ArrayList<>();
			String distance = String.format("%.1f", entity.position().distanceTo(center));
			one.add("  " + describeEntity(entity) + " @ " + distance + "m");
			if (entity instanceof Display.TextDisplay textDisplay) {
				describeTextDisplay(textDisplay, one);
			} else if (entity instanceof Display.ItemDisplay itemDisplay) {
				var state = itemDisplay.itemRenderState();
				appendStack(one, "展示物品", state != null ? state.itemStack() : itemDisplay.getItemStack());
				var displayState = itemDisplay.renderState();
				if (displayState != null && displayState.transformation() != null) {
					one.add("    变换 scale=" + displayState.transformation().get(1.0F).scale()
						+ " translation=" + displayState.transformation().get(1.0F).translation());
				}
			} else if (entity instanceof Display.BlockDisplay blockDisplay) {
				var state = blockDisplay.blockRenderState();
				if (state != null) {
					one.add("    展示方块: " + state.blockState());
				}
				var displayState = blockDisplay.renderState();
				if (displayState != null && displayState.transformation() != null) {
					one.add("    变换 scale=" + displayState.transformation().get(1.0F).scale()
						+ " translation=" + displayState.transformation().get(1.0F).translation());
				}
			} else if (entity instanceof ItemFrame frame) {
				appendStack(one, "展示框物品", frame.getItem());
			} else if (entity instanceof net.minecraft.world.entity.LivingEntity living) {
				appendEquipment(living, one);
			}
			all.addAll(one);
			if (shown < MAX_ENTITIES) {
				lines.addAll(one);
			}
			shown++;
		}
		try {
			java.nio.file.Path dump = client.gameDirectory.toPath().resolve("logs").resolve("orqol-look.txt");
			java.nio.file.Files.writeString(dump, String.join(System.lineSeparator(), all),
				java.nio.charset.StandardCharsets.UTF_8);
		} catch (Throwable ignored) {
			// 写不了就不写
		}
		if (found.size() > MAX_ENTITIES) {
			lines.add("  …（还有 " + (found.size() - MAX_ENTITIES) + " 个，完整列表见 logs/orqol-look.txt）");
		}
	}

	/**
	 * 悬浮字（text_display）的原文与样式。
	 *
	 * <p>展示架那张悬停面板到底是什么，只看「有哪些实体」还不够：如果它是 text_display，就得看到
	 * 每行的原文、颜色、删除线和背景色，才能判断是「服务端根本没发中文机会」还是「我们的翻译没命中」。
	 */
	private static void describeTextDisplay(Display.TextDisplay display, java.util.List<String> lines) {
		try {
			Display.TextDisplay.TextRenderState state = display.textRenderState();
			if (state != null) {
				int background = state.backgroundColor() == null ? 0 : state.backgroundColor().get(1.0F);
				lines.add(String.format("    背景=%08X 标志=0x%02X 行宽=%d", background, state.flags(),
					state.lineWidth()));
			}
			Component text = display.getText();
			if (text == null) {
				lines.add("    文本: <null>");
				return;
			}
			lines.add("    文本原文: " + escape(text.getString()));
			int index = 0;
			for (Component piece : text.toFlatList()) {
				if (index >= 16) {
					lines.add("      …（更多片段省略）");
					break;
				}
				net.minecraft.network.chat.Style style = piece.getStyle();
				String colour = style.getColor() == null ? "默认" : "#" + style.getColor().getValue();
				lines.add("      段" + index++ + " \"" + escape(piece.getString()) + "\" 颜色=" + colour
					+ (style.isStrikethrough() ? " 删除线" : "")
					+ (style.isItalic() ? " 斜体" : "")
					+ (style.getFont() == null ? "" : " 字体=" + style.getFont()));
			}
		} catch (Throwable t) {
			lines.add("    读取 text_display 失败: " + t);
		}
	}

	/** 生物（假人就是 armor_stand）身上穿了什么、手里拿什么。 */
	private static void appendEquipment(net.minecraft.world.entity.LivingEntity living,
			java.util.List<String> lines) {
		try {
			java.util.List<String> parts = new java.util.ArrayList<>();
			for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
				ItemStack stack = living.getItemBySlot(slot);
				if (stack != null && !stack.isEmpty()) {
					parts.add(slot.getName() + "=" + BuiltInRegistries.ITEM.getKey(stack.getItem()));
				}
			}
			if (!parts.isEmpty()) {
				lines.add("    装备: " + String.join(", ", parts));
			}
			Component custom = living.getCustomName();
			if (custom != null) {
				lines.add("    自定义名: " + escape(custom.getString()));
			}
		} catch (Throwable ignored) {
			// 装备读不到就算了，这只是排查信息。
		}
	}

	private static String escape(String text) {
		if (text == null) {
			return "<null>";
		}
		String value = text.replace("\\", "\\\\").replace("\n", "\\n");
		return value.length() > 300 ? value.substring(0, 300) + "…" : value;
	}

	private static String describeEntity(Entity entity) {
		StringBuilder text = new StringBuilder(entity.getType().toShortString());
		text.append(" (#").append(entity.getId());
		if (entity instanceof Slime slime) {
			text.append(", size=").append(slime.getSize());
		}
		if (entity.isInvisible()) {
			text.append(", 隐形");
		}
		text.append(')');
		return text.toString();
	}

	private static void appendStack(java.util.List<String> lines, String label, ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			lines.add("    " + label + ": <空>");
			return;
		}
		lines.add("    " + label + ": " + BuiltInRegistries.ITEM.getKey(stack.getItem()) + " x" + stack.getCount());
		String components = stack.getComponents().toString();
		lines.add("    组件: " + (components.length() > 700 ? components.substring(0, 700) + "…" : components));
	}

	public static Component line(String text) {
		return Component.literal(text);
	}
}
