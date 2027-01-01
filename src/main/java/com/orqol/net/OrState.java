package com.orqol.net;

import com.orqol.chat.QuickHomeSlots;
import com.orqol.lang.PlaceNames;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务器下发的状态：当前位置、实体多行名牌、实体背饰。
 *
 * <p>目前只做数据落地与日志，渲染层随后接（多行名牌 / 背包背饰槽）。
 */
public final class OrState {
	public static final LocationBar LOCATION_BAR = new LocationBar();
	public static final QuickHomeSlots HOMES = new QuickHomeSlots();
	private static volatile String location;
	private static volatile boolean inOriginIsles;
	private static final Map<Integer, List<Component>> NAME_LINES = new HashMap<>();
	private static final Map<Integer, Double> NAME_OFFSETS = new HashMap<>();
	private static final Map<Integer, ItemStack> BACK_ITEMS = new HashMap<>();

	private OrState() {
	}

	public static void setLocation(String value) {
		location = value;
		inOriginIsles = PlaceNames.isOriginIsles(value);
		if (value == null) {
			LOCATION_BAR.clear();
		}
	}

	/** Prefer the server's explicit position. Fall back to the untranslated HUD on clients without it. */
	public static String locationOrBar() {
		String current = location;
		return current == null || current.isBlank() ? LOCATION_BAR.location() : current;
	}

	public static boolean inOriginIsles() {
		return inOriginIsles;
	}

	public static String location() {
		return location;
	}

	public static void addNameLine(int entityId, Component line) {
		synchronized (NAME_LINES) {
			NAME_LINES.computeIfAbsent(entityId, id -> new ArrayList<>()).add(line);
		}
	}

	public static void setNameLine(int entityId, int index, Component line) {
		synchronized (NAME_LINES) {
			List<Component> lines = NAME_LINES.computeIfAbsent(entityId, id -> new ArrayList<>());
			while (lines.size() <= index) {
				lines.add(Component.empty());
			}
			lines.set(index, line);
		}
	}

	public static void removeNameLine(int entityId, int index) {
		synchronized (NAME_LINES) {
			List<Component> lines = NAME_LINES.get(entityId);
			if (lines != null && index >= 0 && index < lines.size()) {
				lines.remove(index);
			}
			if (lines != null && lines.isEmpty()) {
				NAME_LINES.remove(entityId);
			}
		}
	}

	public static void setNameOffset(int entityId, double offset) {
		synchronized (NAME_OFFSETS) {
			NAME_OFFSETS.put(entityId, offset);
		}
	}

	public static List<Component> nameLines(int entityId) {
		synchronized (NAME_LINES) {
			return NAME_LINES.get(entityId);
		}
	}

	public static double nameOffset(int entityId, double fallback) {
		synchronized (NAME_OFFSETS) {
			return NAME_OFFSETS.getOrDefault(entityId, fallback);
		}
	}

	/** 实体卸载时清掉它的名牌状态，避免客户端实体 ID 复用时把旧行挂到新实体上。 */
	public static void removeEntity(int entityId) {
		synchronized (NAME_LINES) {
			NAME_LINES.remove(entityId);
		}
		synchronized (NAME_OFFSETS) {
			NAME_OFFSETS.remove(entityId);
		}
	}

	/** 性能探针用：观察主城大量动画名牌是否让状态表无限增长。 */
	public static int nameOffsetCount() {
		synchronized (NAME_OFFSETS) {
			return NAME_OFFSETS.size();
		}
	}

	public static int nameLineEntityCount() {
		synchronized (NAME_LINES) {
			return NAME_LINES.size();
		}
	}

	public static int nameLineCount() {
		synchronized (NAME_LINES) {
			int count = 0;
			for (List<Component> lines : NAME_LINES.values()) {
				count += lines.size();
			}
			return count;
		}
	}

	public static void setBackItem(int entityId, ItemStack stack) {
		synchronized (BACK_ITEMS) {
			if (stack.isEmpty()) {
				BACK_ITEMS.remove(entityId);
			} else {
				BACK_ITEMS.put(entityId, stack);
			}
		}
	}

	public static ItemStack backItem(int entityId) {
		synchronized (BACK_ITEMS) {
			return BACK_ITEMS.getOrDefault(entityId, ItemStack.EMPTY);
		}
	}

	public static void clear() {
		setLocation(null);
		QuickHomeSync.reset();
		HOMES.clear();
		synchronized (NAME_LINES) {
			NAME_LINES.clear();
		}
		synchronized (NAME_OFFSETS) {
			NAME_OFFSETS.clear();
		}
		synchronized (BACK_ITEMS) {
			BACK_ITEMS.clear();
		}
	}
}
