package com.orqol.crafting;

import com.orqol.BuildInfo;
import com.orqol.OrQol;
import com.orqol.blocks.OrqolGate;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.config.OrqolConfig;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.item.crafting.display.SmithingRecipeDisplay;
import net.minecraft.world.item.crafting.display.StonecutterRecipeDisplay;
import net.minecraft.world.level.Level;

/**
 * Origin Realms sends its custom content as ordinary base items (paper, stick, firework_star, …)
 * with a Polymer id inside {@code custom_data}. The server's recipe-book requirements only carry
 * item ids, so vanilla sees "has paper" and marks every paper-based custom recipe craftable.
 *
 * <p>The server does send the real ingredient identities in the recipe display
 * ({@code ItemStackSlotDisplay} with the custom components). This class uses those display
 * ingredients — resolved to base item + custom identity — for the recipe book's craftability test
 * instead of the component-less {@code craftingRequirements}. Normal recipes behave exactly as
 * before, because their display and requirements contain the same ordinary items.
 *
 * <p>Only the client-side craftability marking/filtering changes; placing a recipe still goes
 * through the server's normal recipe placement.
 */
public final class RecipeBookCrafting {
	private static final int CACHE_LIMIT = 4096;
	private static final Resolved FALLBACK = new Resolved(Collections.emptyList(), true);
	private static final IdentityHashMap<RecipeDisplayEntry, Resolved> CACHE = new IdentityHashMap<>();
	private static Level cacheLevel;
	private static ContextMap context;
	private static boolean announced;

	private RecipeBookCrafting() {
	}

	/** Used by the StackedItemContents mixin and by ingredient resolution. */
	public static String identityOf(ItemStack stack) {
		String base = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
		String polymer = CustomBlockItemPredictor.polymerId(stack);
		if (polymer != null && !polymer.equals(base)) {
			return "polymer:" + polymer;
		}
		var model = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		if (model != null) {
			return "cmd:" + base + "=" + model;
		}
		return "item:" + base;
	}

	public static boolean canCraft(RecipeDisplayEntry entry, StackedItemContents contents) {
		OrqolConfig config = OrqolConfig.get();
		if (!(contents instanceof OrqolRecipeContents identityContents)
				|| !config.recipeBookCustomItems || config.safeMode
				|| !OrqolGate.isOriginRealms()) {
			return entry.canCraft(contents);
		}
		if (BuildInfo.probe() && !announced) {
			announced = true;
			OrQol.LOGGER.info("[ORQoL][recipe] 合成书改用配方显示里的真实物品身份判断可合成");
		}
		Resolved resolved = resolved(entry);
		if (resolved.fallback) {
			return entry.canCraft(contents);
		}
		return IngredientMatcher.canMatch(resolved.cells, identityContents.orqol$identityCounts());
	}

	private static Resolved resolved(RecipeDisplayEntry entry) {
		Minecraft minecraft = Minecraft.getInstance();
		Level level = minecraft.level;
		if (level != cacheLevel) {
			CACHE.clear();
			cacheLevel = level;
			context = null;
		}
		Resolved resolved = CACHE.get(entry);
		if (resolved != null) {
			return resolved;
		}
		if (CACHE.size() >= CACHE_LIMIT) {
			CACHE.clear();
		}
		resolved = resolve(entry, level);
		CACHE.put(entry, resolved);
		return resolved;
	}

	private static Resolved resolve(RecipeDisplayEntry entry, Level level) {
		Optional<List<Ingredient>> requirements = entry.craftingRequirements();
		if (requirements.isEmpty() || level == null) {
			return FALLBACK;
		}
		if (context == null) {
			context = SlotDisplayContext.fromLevel(level);
		}
		try {
			List<List<String>> cells = switch (entry.display()) {
				case ShapedCraftingRecipeDisplay shaped -> shapedCells(shaped);
				case ShapelessCraftingRecipeDisplay shapeless -> shapelessCells(shapeless);
				case FurnaceRecipeDisplay furnace -> singleCell(furnace.ingredient());
				case SmithingRecipeDisplay smithing -> smithingCells(smithing);
				case StonecutterRecipeDisplay stonecutter -> singleCell(stonecutter.input());
				default -> null;
			};
			if (cells == null || cells.size() != requirements.get().size()) {
				return FALLBACK;
			}
			return new Resolved(Collections.unmodifiableList(cells), false);
		} catch (RuntimeException e) {
			return FALLBACK;
		}
	}

	private static List<List<String>> shapedCells(ShapedCraftingRecipeDisplay display) {
		List<List<String>> cells = new ArrayList<>();
		for (SlotDisplay ingredient : display.ingredients()) {
			if (ingredient instanceof SlotDisplay.Empty) {
				continue;
			}
			List<String> options = options(ingredient);
			if (options == null) {
				return null;
			}
			cells.add(options);
		}
		return cells;
	}

	private static List<List<String>> shapelessCells(ShapelessCraftingRecipeDisplay display) {
		List<List<String>> cells = new ArrayList<>();
		for (SlotDisplay ingredient : display.ingredients()) {
			List<String> options = options(ingredient);
			if (options == null) {
				return null;
			}
			cells.add(options);
		}
		return cells;
	}

	private static List<List<String>> singleCell(SlotDisplay ingredient) {
		List<String> options = options(ingredient);
		return options == null ? null : List.of(options);
	}

	private static List<List<String>> smithingCells(SmithingRecipeDisplay display) {
		List<List<String>> cells = new ArrayList<>();
		for (SlotDisplay ingredient : List.of(display.template(), display.base(), display.addition())) {
			List<String> options = options(ingredient);
			if (options == null) {
				return null;
			}
			cells.add(options);
		}
		return cells;
	}

	private static List<String> options(SlotDisplay ingredient) {
		List<ItemStack> stacks = ingredient.resolveForStacks(context);
		if (stacks.isEmpty()) {
			return null;
		}
		LinkedHashSet<String> identities = new LinkedHashSet<>();
		for (ItemStack stack : stacks) {
			if (!stack.isEmpty()) {
				identities.add(identityOf(stack));
			}
		}
		return identities.isEmpty() ? null : new ArrayList<>(identities);
	}

	/** One resolved recipe: ingredient cells with full identities, or a reason to use vanilla. */
	private record Resolved(List<List<String>> cells, boolean fallback) {
	}
}
