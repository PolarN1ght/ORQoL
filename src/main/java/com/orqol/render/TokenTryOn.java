package com.orqol.render;

import com.orqol.OrQol;
import com.orqol.api.OrqolRenderState;
import com.orqol.crafting.BrowserItems;
import com.orqol.gui.AuctionListing;
import com.orqol.render.TryOnModels.Outfit;
import com.orqol.render.TryOnModels.Slot;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Util;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Client-only presentation. The player's equipment and the hovered stack are never changed. */
public final class TokenTryOn {
	private static Map<String, Outfit> outfits = Map.of();
	private static String hovered, last;
	private static long started, lastFrame;
	private static final com.orqol.util.RetryGuard<String> errors = new com.orqol.util.RetryGuard<>(512);

	private TokenTryOn() {}

	public static void reload(ResourceManager manager) {
		hovered = last = null;
		outfits = Map.of();
		errors.clear();
		CaptureNetPreview.reset();
		var loader = FabricLoader.getInstance();
		if (!loader.isModLoaded("itemzoomer")) return;
		var stars = TryOnModels.dispatch(manager, "firework_star");
		CaptureNetPreview.reload(manager, stars);
		if (!(loader.isModLoaded("roughlyenoughitems") || loader.isModLoaded("jei"))) return;
		try {
			outfits = TryOnModels.load(manager, stars);
		} catch (IOException | RuntimeException ex) {
			OrQol.LOGGER.warn("[ORQoL] Could not load cosmetic previews", ex);
		}
	}

	public static void hoverAuction(ItemStack stack) {
		if (outfits.isEmpty() || !stack.has(DataComponents.CUSTOM_DATA) || !BrowserItems.active()) return;
		if (AuctionListing.matches(stack)) hover(stack);
	}

	// Item Zoomer copies its current stack for the animation. Keep only its canonical ID.
	public static void hover(ItemStack stack) {
		hovered = null;
		if (stack == null || outfits.isEmpty()) return;
		String id = BrowserItems.searchKey(stack);
		if (id != null && outfits.containsKey(id)) hovered = id;
	}

	public static PictureInPictureRenderState preview(PictureInPictureRenderState picture, ItemStack token) {
		if (hovered == null || errors.blocked(hovered) || !hovered.equals(BrowserItems.searchKey(token))) return picture;
		var mc = Minecraft.getInstance();
		int size = Math.min(picture.x1() - picture.x0(), picture.y1() - picture.y0());
		if (mc.player == null || mc.level == null || size < 16) return picture;
		try {
			long now = Util.getMillis();
			if (!hovered.equals(last) || now - lastFrame > 400) started = now;
			last = hovered;
			lastFrame = now;
			var result = pose(mc, outfits.get(hovered), picture, size, (now - started) / 1000f);
			errors.success(hovered);
			return result;
		} catch (RuntimeException | LinkageError ex) {
			if (errors.fail(hovered)) OrQol.LOGGER.warn("[ORQoL] Falling back to the zoomed token for {}", hovered, ex);
			return picture;
		}
	}

	private static PictureInPictureRenderState pose(Minecraft mc, Outfit outfit, PictureInPictureRenderState box,
			int size, float seconds) {
		var avatar = new AvatarRenderState();
		avatar.entityType = EntityTypes.PLAYER;
		avatar.skin = mc.player.getSkin();
		avatar.showCape = false;
		avatar.boundingBoxHeight = 1.8f;
		avatar.boundingBoxWidth = .6f;
		avatar.eyeHeight = 1.62f;
		avatar.lightCoords = LightCoordsUtil.FULL_BRIGHT;
		avatar.ageInTicks = seconds * 20;
		// Inventory convention: 180 degrees faces the viewer. Hold the informative side first.
		boolean back = outfit.slot() == Slot.BACK;
		float turn = Math.max(0, seconds - .85f);
		avatar.bodyRot = (back ? 22 : 155) + (outfit.slot() == Slot.BALLOON
			? 12 * (float) Math.sin(seconds) : (turn * 46) % 360);
		var resolver = mc.getItemModelResolver();
		var item = outfit.primary();
		ItemStackRenderState model;
		switch (outfit.slot()) {
			case HAT -> {
				model = avatar.headItem;
				resolver.updateForLiving(model, item, ItemDisplayContext.HEAD, mc.player);
			}
			case BACK, BALLOON -> {
				model = ((OrqolRenderState) avatar).orqol$getBackItemState();
				// HEAD also carries the pack's scale, kite tilt and multipart offsets.
				var context = ItemDisplayContext.HEAD;
				resolver.updateForLiving(model, item, context, mc.player);
				for (int i = 1; i < outfit.models().size(); i++)
					resolver.appendItemLayers(model, outfit.part(i), context, mc.level, mc.player, 0);
			}
			case HAND -> {
				model = avatar.rightHandItemState;
				avatar.rightHandItemStack = item;
				avatar.rightArmPose = HumanoidModel.ArmPose.ITEM;
				resolver.updateForLiving(model, item, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, mc.player);
				if (outfit.models().size() == 2) {
					var left = outfit.part(1);
					avatar.leftHandItemStack = left;
					avatar.leftArmPose = HumanoidModel.ArmPose.ITEM;
					resolver.updateForLiving(avatar.leftHandItemState, left, ItemDisplayContext.THIRD_PERSON_LEFT_HAND, mc.player);
				}
			}
			default -> { return box; }
		}
		if (model.isEmpty()) return box;
		var bounds = model.getModelBoundingBox();
		var balloon = outfit.slot() == Slot.BALLOON
			? BackSwagLayer.Balloon.frame(bounds, avatar.ageInTicks, outfit.models().size() > 1) : null;
		if (balloon != null) {
			avatar.setData(BackSwagLayer.BALLOON, balloon);
			// The inventory camera mirrors X. Anchor the vanilla lead to the preview hand only.
			var lead = new EntityRenderState.LeashState();
			lead.offset = lead.start = new Vec3(-.36, .91, 0);
			lead.end = new Vec3(-balloon.x(), balloon.y(), 0);
			lead.startBlockLight = lead.endBlockLight = lead.startSkyLight = lead.endSkyLight = 15;
			lead.slack = false;
			avatar.leashStates = List.of(lead);
		}
		double height = switch (outfit.slot()) {
			case HAT -> Math.max(2.0, 1.75 + bounds.maxY * .625);
			case BACK -> Math.max(2, 3.575 + bounds.maxY * .625);
			case HAND -> Math.max(2.15, 1.1 + bounds.maxZ + .4 * bounds.maxY);
			case BALLOON -> balloon.height();
		};
		double width = switch (outfit.slot()) {
			case HAT, BACK -> 1.25 * Math.hypot(Math.max(-bounds.minX, bounds.maxX), Math.max(-bounds.minZ, bounds.maxZ));
			case HAND -> Math.max(Math.max(bounds.getXsize(), bounds.getYsize()) + .65, .85 + 2 * bounds.maxX);
			case BALLOON -> balloon.width();
		};
		float scale = (float) (size * .92 / Math.max(height, width));
		var tilt = new Quaternionf().rotateX(.07f);
		float centerX = balloon == null ? 0 : balloon.width() / 2 - .65f;
		return new GuiEntityRenderState(avatar, new Vector3f(-centerX, (float) height / 2, 0),
			new Quaternionf().rotateZ((float) Math.PI).mul(tilt), tilt,
			box.x0(), box.y0(), box.x1(), box.y1(), scale, box.scissorArea());
	}
}
