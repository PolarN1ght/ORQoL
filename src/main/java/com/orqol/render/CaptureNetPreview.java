package com.orqol.render;

import com.mojang.math.Transformation;
import com.orqol.OrQol;
import com.orqol.crafting.BrowserItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.ItemDisplayEntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.Util;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.util.Map;

/** One local render snapshot for the current hover. No spawning, ticking, equipping or sending packets. */
public final class CaptureNetPreview {
	private static CaptureNetModels models;
	private static ItemStack hovered, previous;
	private static Frame cached;
	private static long start, seen;
	private static boolean warned;

	private CaptureNetPreview() {}

	static void reset() {
		clear();
		models = null;
		warned = false;
	}

	public static void clear() {
		hovered = previous = null;
		cached = null;
	}

	static void reload(ResourceManager manager, Map<String, Float> stars) {
		if (stars.isEmpty()) return;
		try {
			models = new CaptureNetModels(manager, stars);
		} catch (IOException | RuntimeException e) {
			OrQol.LOGGER.warn("[ORQoL] Could not load capture net previews", e);
		}
	}

	public static void hover(ItemStack stack) {
		hovered = models != null && stack != null && stack.is(Items.FIREWORK_STAR)
			&& stack.has(DataComponents.CUSTOM_DATA) ? stack : null;
	}

	public static PictureInPictureRenderState preview(PictureInPictureRenderState original, ItemStack copy) {
		if (hovered == null || !ItemStack.isSameItemSameComponents(hovered, copy) || !BrowserItems.active()) return original;
		var mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) return original;
		int size = Math.min(original.x1() - original.x0(), original.y1() - original.y0());
		if (size < 16) return original;
		long now = Util.getMillis();
		if (previous == null || previous.get(DataComponents.CUSTOM_DATA) != hovered.get(DataComponents.CUSTOM_DATA)
				|| previous.get(DataComponents.LORE) != hovered.get(DataComponents.LORE)) {
			previous = hovered.copy();
			cached = null;
			start = now;
			try {
				var mob = CaptureNetContents.read(previous);
				if (mob != null) cached = create(mc, mob);
			} catch (RuntimeException | LinkageError ex) {
				if (!warned) OrQol.LOGGER.warn("[ORQoL] Keeping original capture net preview", ex);
				warned = true;
			}
		}
		if (cached == null) return original;
		if (now - seen > 400) start = now;
		seen = now;
		return cached.picture(original, size, (now - start) / 1000f);
	}

	private static Frame create(Minecraft mc, CaptureNetContents mob) {
		var model = models.find(mob);
		if (model == null) return null;
		if (model.vanilla() != null) return vanilla(mc, model.vanilla(), mob);
		var state = new ItemDisplayEntityRenderState();
		state.entityType = EntityTypes.ITEM_DISPLAY;
		state.lightCoords = LightCoordsUtil.FULL_BRIGHT;
		if (!model.assemble(mc, state.item)) return null;
		var box = state.item.getModelBoundingBox();
		var center = box.getCenter();
		// ItemDisplayRenderer rotates the item by pi on Y. Undo its offset about that axis.
		var offset = new Transformation(new Vector3f((float) center.x, (float) -center.y, (float) center.z),
			new Quaternionf(), new Vector3f(1), new Quaternionf());
		state.renderState = new Display.RenderState(Display.GenericInterpolator.constant(offset),
			Display.BillboardConstraints.FIXED, -1, Display.FloatInterpolator.constant(0),
			Display.FloatInterpolator.constant(0), -1);
		float width = (float) Math.hypot(box.getXsize(), box.getZsize());
		float height = (float) box.getYsize();
		float span = Math.max(width, height + width * .15f);
		if (!Float.isFinite(span) || span < .01f) return null;
		boolean posed = model.pet() != null || model.icon();
		return new Frame(state, 0, span, posed ? 0 : 145, posed ? 0 : -10, !model.icon());
	}

	private static Frame vanilla(Minecraft mc, String name, CaptureNetContents mob) {
		var type = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace(name));
		if (type == null || !(type.create(mc.level, EntitySpawnReason.LOAD) instanceof LivingEntity entity)) return null;
		entity.setId(-1); // Required by the item renderer even though this entity never joins the level.
		if (!mob.appearance().isEmpty())
			entity.load(TagValueInput.create(ProblemReporter.DISCARDING, mc.level.registryAccess(), mob.appearance()));
		entity.setPos(mc.player.position());
		var state = mc.getEntityRenderDispatcher().getRenderer(entity).createRenderState(entity, 1f);
		state.lightCoords = LightCoordsUtil.FULL_BRIGHT;
		state.nameTag = null;
		state.shadowPieces.clear();
		state.leashStates = null;
		if (state instanceof LivingEntityRenderState living) {
			living.bodyRot = 180;
			living.xRot = living.yRot = living.walkAnimationSpeed = 0;
		}
		float width = state.boundingBoxWidth, height = state.boundingBoxHeight;
		float span = Math.max(height * 1.18f, width * 1.65f);
		if (!Float.isFinite(span) || span < .01f) return null;
		// Collision boxes exclude ears, tails, wings and tentacles. Allow for the whole turn.
		boolean baby = entity.isBaby();
		float fit = switch (name) {
			case "guardian", "elder_guardian", "ocelot" -> 2.85f;
			case "fox", "cat", "silverfish", "axolotl" -> 2.35f;
			case "wolf" -> baby ? 2.35f : 1.75f;
			case "dolphin", "phantom", "allay", "sniffer", "rabbit" -> 1.85f;
			case "squid", "glow_squid", "nautilus", "zombie_nautilus", "salmon", "hoglin", "zoglin" -> 1.65f;
			case "donkey", "mule", "cow", "mooshroom", "goat" -> baby ? 1.85f : 1.35f;
			case "horse", "skeleton_horse", "zombie_horse", "camel", "camel_husk", "polar_bear", "panda",
					"cod", "pig", "llama", "trader_llama", "ravager", "turtle", "chicken", "copper_golem" -> 1.5f;
			case "ghast", "happy_ghast", "frog", "bee", "cave_spider", "sheep", "vex", "witch", "tadpole",
					"armadillo", "warden" -> 1.35f;
			default -> 1.15f;
		};
		float lift = switch (name) {
			case "squid", "glow_squid" -> baby ? -.12f : -.43f;
			case "ghast" -> -.25f;
			case "happy_ghast", "phantom", "tropical_fish" -> -.14f;
			case "rabbit" -> baby ? .35f : .25f;
			case "donkey", "mule" -> baby ? .41f : .1f;
			case "wolf", "bee", "mooshroom", "cow", "llama" -> baby ? .23f : .1f;
			case "cat", "fox", "ocelot" -> baby ? .16f : 0;
			case "horse", "skeleton_horse", "zombie_horse", "camel", "camel_husk", "goat", "chicken",
					"copper_golem", "witch", "hoglin", "warden" -> .13f;
			default -> 0;
		};
		return new Frame(state, height / 2 + span * lift, span * fit, -32, -10, true);
	}

	private record Frame(EntityRenderState state, float centerY, float span, float yaw, float pitch, boolean turn) {
		GuiEntityRenderState picture(PictureInPictureRenderState area, int size, float seconds) {
			float angle = yaw + (turn ? Math.max(0, seconds - .85f) * 38 % 360 : 0);
			var tilt = new Quaternionf().rotationX((float) Math.toRadians(pitch));
			var rotation = new Quaternionf().rotationZ((float) Math.PI).mul(tilt).rotateY((float) Math.toRadians(angle));
			return new GuiEntityRenderState(state, new Vector3f(0, centerY, 0), rotation, tilt,
				area.x0(), area.y0(), area.x1(), area.y1(), size * .91f / span, area.scissorArea());
		}
	}
}
