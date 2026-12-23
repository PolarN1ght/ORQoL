package com.orqol.crafting;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure matching logic for the recipe book: can every ingredient cell be filled with a distinct
 * available item (each identity has a limited count)? No Minecraft classes, so it can be unit-tested.
 *
 * <p>This is a bipartite b-matching: cells have capacity 1, identities have the available count.
 * The augmenting-path search below reassigns already-matched cells when an identity is full.
 */
public final class IngredientMatcher {
	private IngredientMatcher() {
	}

	public static <T> boolean canMatch(List<? extends List<T>> cells, Map<T, Integer> available) {
		if (cells == null || cells.isEmpty()) {
			return true;
		}
		if (available == null || available.isEmpty()) {
			return false;
		}
		// Keep only identities that are actually present, then sort the tightest cells first.
		List<List<T>> options = new ArrayList<>(cells.size());
		for (List<T> cell : cells) {
			if (cell == null || cell.isEmpty()) {
				return false;
			}
			LinkedHashSet<T> filtered = new LinkedHashSet<>();
			for (T option : cell) {
				if (option != null && available.getOrDefault(option, 0) > 0) {
					filtered.add(option);
				}
			}
			if (filtered.isEmpty()) {
				return false;
			}
			options.add(new ArrayList<>(filtered));
		}
		options.sort(Comparator.comparingInt(List::size));

		Map<T, Integer> capacity = new HashMap<>();
		for (List<T> cell : options) {
			for (T option : cell) {
				capacity.put(option, available.get(option));
			}
		}
		Map<T, List<Integer>> matched = new HashMap<>();
		for (int cell = 0; cell < options.size(); cell++) {
			if (!augment(cell, options, capacity, matched, new HashSet<>())) {
				return false;
			}
		}
		return true;
	}

	private static <T> boolean augment(int cell, List<List<T>> cells, Map<T, Integer> capacity,
			Map<T, List<Integer>> matched, Set<T> seen) {
		for (T option : cells.get(cell)) {
			if (!seen.add(option)) {
				continue;
			}
			List<Integer> users = matched.computeIfAbsent(option, key -> new ArrayList<>());
			if (users.size() < capacity.get(option)) {
				users.add(cell);
				return true;
			}
			// The identity is full: try to move one of its current users to another option.
			for (int i = 0; i < users.size(); i++) {
				int other = users.get(i);
				if (augment(other, cells, capacity, matched, seen)) {
					users.set(i, cell);
					return true;
				}
			}
		}
		return false;
	}
}
