package com.orqol.client;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import com.orqol.gui.MenuText;
import com.orqol.lang.Lang;
import com.orqol.stash.StashGate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.phys.Vec3;

/** Scan loaded models on the client thread, even when they are behind the player. */
public final class BalloonAlerts {
	private static final BalloonTracker tracker = new BalloonTracker();
	private static final List<Vec3> sounds = new ArrayList<>();
	// EntityCulling can sample on its worker. Never mutate a published identity set.
	private static volatile Set<Entity> highlighted = Collections.emptySet();
	private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND};
	private static long tick;
	private static int session;

	private BalloonAlerts() {}

	public static void register() {
		ClientTickEvents.END_CLIENT_TICK.register(BalloonAlerts::tick);
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((mc, level) -> clear());
		ClientPlayConnectionEvents.DISCONNECT.register((listener, mc) -> clear());
	}

	private static void clear() {
		tracker.clear();
		sounds.clear();
		highlighted = Collections.emptySet();
		tick = 0;
		session++;
	}

	private static boolean enabled(Minecraft mc) {
		return mc.level != null && mc.player != null && StashGate.active(OrqolConfig.get().balloonAlerts);
	}

	public static boolean relevant(Identifier id) {
		return BalloonTracker.flyingSound(id.getNamespace(), id.getPath())
			|| BalloonTracker.endingSound(id.getNamespace(), id.getPath());
	}

	public static void heard(Minecraft mc, Identifier id, Vec3 position) {
		if (!enabled(mc)) return;
		if (BalloonTracker.flyingSound(id.getNamespace(), id.getPath())) {
			sounds.add(position);
		} else if (BalloonTracker.endingSound(id.getNamespace(), id.getPath())) {
			sounds.removeIf(p -> p.subtract(position).horizontalDistanceSqr() <= 16 * 16);
			tracker.endSoundOnly(position);
		}
	}

	public static boolean highlighted(Entity entity) {
		// Recheck just the matched entities in case the envelope has changed into a falling crate.
		return highlighted.contains(entity) && stillFlying(entity);
	}

	public static boolean exemptFromOcclusion(Entity entity) {
		if (!highlighted.contains(entity)) return false;
		// Off-thread callers can only use the last complete scan, never inspect live equipment.
		return !Minecraft.getInstance().isSameThread() || stillFlying(entity);
	}

	private static boolean stillFlying(Entity entity) {
		return !entity.isRemoved() && enabled(Minecraft.getInstance()) && identify(entity) != null;
	}

	private static void tick(Minecraft mc) {
		if (!enabled(mc)) {
			if (tick != 0 || !sounds.isEmpty()) clear();
			return;
		}
		if (tick++ % 5 != 0) return;
		tracker.expire(tick);
		Set<Entity> flying = Collections.emptySet();
		// Equipment and display metadata can arrive several ticks after the entity.
		for (var entity : mc.level.entitiesForRendering()) {
			if (entity.isRemoved()) continue;
			String name = identify(entity);
			if (name == null) continue;
			if (flying.isEmpty()) flying = Collections.newSetFromMap(new IdentityHashMap<>(2));
			flying.add(entity);
			var target = tracker.observe(entity.getUUID(), entity.position(), tick);
			if (target != null) notify(mc, name, target, entity.getClass().getSimpleName());
		}
		highlighted = flying;
		// Give the actual model priority over the generic flight cue from the same tick.
		for (var position : sounds) {
			var target = tracker.observe(null, position, tick);
			if (target != null) notify(mc, "Balloon Crate", target, "idle");
		}
		sounds.clear();
	}

	static String identify(Entity entity) {
		if (entity instanceof Display.ItemDisplay display) {
			var state = display.itemRenderState();
			return state == null ? null : BalloonModels.detect(state.itemStack());
		}
		if (entity instanceof ArmorStand stand) {
			for (var slot : SLOTS) {
				String name = BalloonModels.detect(stand.getItemBySlot(slot));
				if (name != null) return name;
			}
		}
		if (entity instanceof ItemFrame frame) return BalloonModels.detect(frame.getItem());
		return null;
	}

	private static void notify(Minecraft mc, String name, BalloonTracker.Sighting target, String source) {
		boolean en = MenuText.english();
		String title = en ? name + " spotted" : "发现" + Lang.translateText(name);
		String hint = BalloonTracker.hint(mc.player.position(), target.position(), en);
		mc.gui.toastManager().addToast(new BalloonToast(target, Component.literal(title), hint));
		OrQol.LOGGER.info("[OR+] Balloon detected: {} ({})", name, source);
	}

	private static final class BalloonToast extends SystemToast {
		private final int origin = session;
		private final BalloonTracker.Sighting target;
		private final Component title;
		private String hint;
		private long refreshed = tick;

		BalloonToast(BalloonTracker.Sighting target, Component title, String hint) {
			super(new SystemToastId(), title, Component.literal(hint));
			this.title = title;
			this.target = target;
			this.hint = hint;
		}

		@Override
		public void update(ToastManager manager, long visibleFor) {
			var mc = manager.getMinecraft();
			if (session != origin || !enabled(mc) || target.lost(tick)) {
				forceHide();
			} else if (tick - refreshed >= 5) {
				refreshed = tick;
				String next = BalloonTracker.hint(mc.player.position(), target.position(), MenuText.english());
				if (!hint.equals(next)) {
					hint = next;
					reset(title, Component.literal(next));
				}
			}
			// Keep the vanilla animation and forceHide handling, but the sighting owns the lifetime.
			super.update(manager, 0L);
		}
	}
}
