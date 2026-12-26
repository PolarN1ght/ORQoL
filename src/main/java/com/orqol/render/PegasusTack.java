package com.orqol.render;

import com.orqol.blocks.OrqolGate;
import com.orqol.compat.jade.JadeEntityNames;
import com.orqol.config.OrqolConfig;
import java.util.ArrayList;
import net.minecraft.client.renderer.entity.state.ItemDisplayEntityRenderState;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Display.ItemDisplay;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** Fit the server's separate horse equipment displays to the animated Frozen Pegasus. */
public final class PegasusTack {
	private static final String HEAD = "frozen_pegasus__head";
	private static final String BODY = "frozen_pegasus__body";
	private static final Identifier LEATHER = Identifier.withDefaultNamespace("custom/entities/pets/pet_horse/horse_saddle");
	// The original saddle is centred at (8,11.5,3.5). The empty ice saddle pivot and the
	// pack's saddle geometry give (8,14,15) in body coordinates. Leave 0.25 px clearance.
	private static final Matrix4f SADDLE = new Matrix4f().translation(8/16f, 14/16f, 15/16f)
		.scale(12.5f / 11, 1.25f, 1.25f).translate(-8/16f, -11.5f/16, -3.5f/16);
	private static ItemQuads originalBridle, fittedBridle;

	private PegasusTack() {}

	private static String part(ItemDisplay display) {
		var item = display.itemRenderState();
		return item == null ? null : JadeEntityNames.petHorsePart(item.itemStack());
	}

	public static void fit(ItemDisplay gear, ItemDisplayEntityRenderState state, float partial) {
		String part = part(gear);
		if (part == null || state.renderState == null || state.item.activeLayerCount == 0) return;
		int bodyOffset = switch (part) {
			case "bridle" -> 8;
			case "reins" -> 7;
			case "saddle" -> 5;
			default -> 0;
		};
		if (bodyOffset == 0) return;
		if (OrqolConfig.get().safeMode || !OrqolGate.isOriginRealms()) return;

		var layer = state.item.layers[0];
		if (layer.specialRenderer != null || layer.quads.all().isEmpty()) return;
		var sprite = layer.quads.all().getFirst().materialInfo().sprite().contents().name();
		if (!LEATHER.equals(sprite)) return;
		Rig rig = findRig(gear, gear.getId() + bodyOffset);
		if (rig == null) return;
		// The server also hides inactive parts by shrinking their displays.
		var scale = state.renderState.transformation().get(state.interpolationProgress).scale();
		if (Math.min(Math.abs(scale.x()), Math.min(Math.abs(scale.y()), Math.abs(scale.z()))) < 0.01f) return;
		boolean saddle = part.equals("saddle");
		ItemDisplay anchor = saddle ? rig.body : rig.head;
		var pose = anchor.renderState();
		float progress = anchor.calculateInterpolationProgress(partial);
		if (saddle) {
			layer.setLocalTransform(SADDLE);
		} else if (part.equals("bridle")) {
			// Baked quads are shared with ordinary horses. Never edit their vertices in place.
			if (layer.quads != originalBridle) {
				fittedBridle = fitBridle(layer.quads);
				originalBridle = layer.quads;
			}
			layer.setQuads(fittedBridle);
		} else {
			Matrix4f reins = reinsTransform(rig, partial, progress);
			if (reins == null) return;
			layer.setLocalTransform(reins);
		}

		// Copy the same interpolated pose as the actual display, including its world origin.
		// Only the per-frame snapshot changes. Keep this item's light, tint, finish and outline.
		var position = anchor.getPosition(partial);
		state.x = position.x;
		state.y = position.y;
		state.z = position.z;
		state.entityYRot = anchor.getYRot(partial);
		state.entityXRot = anchor.getXRot(partial);
		state.interpolationProgress = progress;
		var old = state.renderState;
		state.renderState = new Display.RenderState(pose.transformation(), pose.billboardConstraints(),
			old.brightnessOverride(), old.shadowRadius(), old.shadowStrength(), old.glowColorOverride());
	}

	private record Rig(ItemDisplay head, ItemDisplay body) {}

	private static Rig findRig(ItemDisplay gear, int bodyId) {
		// Live OR layout: empty normal body/head, leather tack, then the skin's body and
		// head nine IDs apart. Check the actual models AND parent/origin, never IDs alone.
		var level = gear.level();
		if (level.getEntity(bodyId) instanceof ItemDisplay body && BODY.equals(part(body))
				&& level.getEntity(bodyId + 9) instanceof ItemDisplay head && HEAD.equals(part(head))
				&& fixed(head) && fixed(body) && sameRig(gear, head) && sameRig(gear, body)
				&& level.getEntity(bodyId - 11) instanceof ItemDisplay base && sameRig(gear, base)
				&& base.itemRenderState() != null && base.itemRenderState().itemStack().isEmpty()) {
			return new Rig(head, body);
		}
		// If ordering changes, accept only a unique pair on the same vehicle.
		Entity root = gear.getRootVehicle();
		if (root == gear && !gear.isVehicle()) return null;
		ItemDisplay head = null, body = null;
		for (var entity : root.getPassengersAndSelf().toList()) {
			if (!(entity instanceof ItemDisplay d) || d == gear || d.isRemoved()) continue;
			String name = part(d);
			if (name == null) continue;
			if (HEAD.equals(name)) {
				if (head != null) return null;
				head = d;
			} else if (BODY.equals(name)) {
				if (body != null) return null;
				body = d;
			} else if (name.equals("head") || name.equals("body") || name.endsWith("_head") || name.endsWith("_body")) {
				return null;
			}
		}
		return fixed(head) && fixed(body) ? new Rig(head, body) : null;
	}

	private static boolean sameRig(ItemDisplay gear, ItemDisplay part) {
		return !part.isRemoved() && (gear.getRootVehicle() == part.getRootVehicle()
			|| gear.distanceToSqr(part) < 0.00390625); // coincident displays, within one model pixel
	}

	private static boolean fixed(ItemDisplay d) {
		return d != null && d.renderState() != null &&
			d.renderState().billboardConstraints() == Display.BillboardConstraints.FIXED;
	}

	static ItemQuads fitBridle(ItemQuads source) {
		var copy = new ArrayList<BakedQuad>(source.all().size());
		for (var q : source.all()) {
			copy.add(new BakedQuad(bridle(q.position0()), bridle(q.position1()), bridle(q.position2()), bridle(q.position3()),
				q.packedUV0(), q.packedUV1(), q.packedUV2(), q.packedUV3(), q.direction(), q.materialInfo()));
		}
		return ItemQuads.split(copy);
	}

	static Vector3f bridle(Vector3fc vertex) {
		// The normal muzzle narrows to 4 px. The ice head stays 7 x 6 px all the
		// way from z=8 to -7. Fit cheek straps, nose band and bit separately.
		float x = vertex.x() * 16 - 8, y = vertex.y() * 16, z = vertex.z() * 16;
		if (Math.abs(x) > 3.15f) {
			x *= 3.7f / 3.3f;
			y = 11 + (y - 10.5f) * (3.2f / 2.8f);
			z = -3.1f + (z - 3.9f) * (10.35f / 6.6f);
		} else if (Math.abs(Math.abs(x) - 2.2f) < 0.05f) {
			x *= 3.65f / 2.2f;
			y = 11 + (y - 10.5f) * (3.15f / 2.7f);
			z -= 7;
		} else {
			x += Math.copySign(1.45f, x);
			y += 0.5f;
			z -= 6.5f;
		}
		return new Vector3f(x + 8, y, z).mul(1/16f);
	}

	// Model space -> world relative to the head origin. ItemDisplayRenderer adds the Y half turn.
	private static Matrix4f pose(ItemDisplay d, float partial, float progress) {
		return new Matrix4f().rotationYXZ((float) Math.toRadians(-d.getYRot(partial)),
				(float) Math.toRadians(d.getXRot(partial)), 0)
			.mul(d.renderState().transformation().get(progress).getMatrix()).rotateY((float) Math.PI);
	}

	private static Matrix4f reinsTransform(Rig rig, float partial, float progress) {
		var head = pose(rig.head, partial, progress);
		var body = pose(rig.body, partial, rig.body.calculateInterpolationProgress(partial));
		var delta = rig.body.getPosition(partial).subtract(rig.head.getPosition(partial));
		// The visible rear tip is in the top texel row (+1 px) of the 3 px strip.
		// Aim just inside the seat so that row meets the leather at y=20.25.
		var end = body.transformPosition(new Vector3f(0, 11.5f/16, 2.5f/16))
			.add((float) delta.x, (float) delta.y, (float) delta.z);
		head.invert().transformPosition(end);
		// Span the bit and front of the seat. The original reins are 16 px long, 6.2 px apart.
		var span = end.sub(0, 2.5f/16, -13.5f/16);
		if (!span.isFinite() || span.z < 0.05f || span.lengthSquared() > 9) return null;
		return new Matrix4f().translation(8/16f, 10.5f/16, -5.5f/16)
			.m00(3.95f / 3.1f).m20(span.x).m21(span.y).m22(span.z)
			.translate(-8/16f, -16/16f, -3.5f/16);
	}
}
