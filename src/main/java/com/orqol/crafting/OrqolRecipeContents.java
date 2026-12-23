package com.orqol.crafting;

import java.util.Map;

/**
 * Implemented on {@code StackedItemContents} by {@code StackedItemContentsMixin}: the same
 * accounted stacks as the vanilla item-only counts, but keyed by the full recipe-book identity
 * (base item, Polymer id or custom_model_data) so custom items do not pretend to be paper/sticks.
 */
public interface OrqolRecipeContents {
	Map<String, Integer> orqol$identityCounts();
}
