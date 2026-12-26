package com.orqol.rei;

import com.orqol.OrQol;
import com.orqol.crafting.BrowserGroups;
import com.orqol.crafting.BrowserItems;
import com.orqol.crafting.RecipeLookup;
import com.orqol.gui.NavigatorBarWidget;
import me.shedaniel.math.Rectangle;
import me.shedaniel.rei.api.client.config.ConfigObject;
import me.shedaniel.rei.api.client.plugins.REIClientPlugin;
import me.shedaniel.rei.api.client.registry.category.CategoryRegistry;
import me.shedaniel.rei.api.client.registry.display.DisplayRegistry;
import me.shedaniel.rei.api.client.registry.display.DynamicDisplayGenerator;
import me.shedaniel.rei.api.client.registry.display.reason.DisplayAdditionReason;
import me.shedaniel.rei.api.client.registry.entry.EntryRegistry;
import me.shedaniel.rei.api.client.registry.screen.ExclusionZones;
import me.shedaniel.rei.api.common.display.Display;
import me.shedaniel.rei.api.common.entry.EntryStack;
import me.shedaniel.rei.api.common.plugins.PluginManager;
import me.shedaniel.rei.api.common.util.EntryIngredients;
import me.shedaniel.rei.api.common.entry.type.VanillaEntryTypes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

import java.io.IOException;
import java.util.*;

/** REI can reload in a worker. Only publish the callbacks here. World access and
 * entry deltas happen on the client thread once REI finishes its reload. */
public final class OriginReiPlugin implements REIClientPlugin {
	private static final Session SESSION = new Session();

	@Override public void registerExclusionZones(ExclusionZones zones) {
		zones.register(InventoryScreen.class, (InventoryScreen screen) -> {
			// The visible widget follows the recipe book and may be clamped at the screen edge.
			for (var child : screen.children()) {
				if (!(child instanceof NavigatorBarWidget bar) || !bar.visible) continue;
				// REI tests only slot corners. A slot can straddle the entire 16px bar.
				var config = ConfigObject.getInstance();
				int cell = (int) Math.ceil(18 * config.getEntrySize());
				int height = Math.max(bar.getHeight(), cell);
				// Focus mode grows the hovered entry to 150% around its centre.
				int margin = config.isFocusModeZoomed() ? (cell + 3) / 4 : 0;
				return List.of(new Rectangle(bar.getX() - margin, bar.getY() - (height - bar.getHeight()) / 2 - margin,
					bar.getWidth() + 2 * margin, height + 2 * margin));
			}
			return List.of();
		});
	}

	@Override public void registerEntries(EntryRegistry registry) {
		SESSION.reloaded = true;
		RecipeLookup.attach(SESSION);
	}

	@Override public void registerCategories(CategoryRegistry registry) {
		registry.add(new CatalogCategory());
	}

	@Override public void registerDisplays(DisplayRegistry registry) {
		registry.registerGlobalDisplayGenerator(SESSION);
	}

	private static final class Session implements RecipeLookup.Browser, DynamicDisplayGenerator<Display> {
		private volatile boolean reloaded;
		private Object connection;
		private List<RecipeCollection> collections;
		private final Map<String, ItemStack> known = new LinkedHashMap<>();
		private final Map<String, ItemStack> observed = new LinkedHashMap<>();
		private final Map<String, ItemStack> book = new LinkedHashMap<>();
		private final Map<String, EntryStack<ItemStack>> published = new HashMap<>();
		private BrowserGroups groups = new BrowserGroups();
		private volatile Map<Display, RecipeDisplayEntry> missing = Map.of();
		private int displayCount;
		private ChestMenu lastMenu;
		private int menuState, ticks;

		@Override public void update(Minecraft mc) {
			if (PluginManager.areAnyReloading()) return;
			EntryRegistry registry = EntryRegistry.getInstance();
			if (registry.isReloading()) return;
			if (reloaded) {
				reloaded = false;
				published.clear(); // REI has discarded the previous registry.
				collections = null;
				missing = Map.of();
			}
			Object current = mc.player != null && mc.level != null && BrowserItems.active() ? mc.getConnection() : null;
			if (current != connection) {
				remove(registry, published.values());
				published.clear();
				collections = null;
				lastMenu = null;
				known.clear();
				observed.clear();
				book.clear();
				missing = Map.of();
				connection = current;
				if (current != null) {
					try {
						known.putAll(BrowserItems.initial());
						groups = BrowserGroups.load();
					}
					catch (IOException ex) { OrQol.LOGGER.warn("[ORQoL] REI item index unavailable", ex); }
				}
			}
			if (current == null) return;

			var next = mc.player.getRecipeBook().getCollections();
			boolean rebuild = next != collections;
			if (rebuild) {
				collections = next;
				rebuildBook(mc);
			}
			// REI drains its server packet queue on a separate 20-tick schedule.
			if (!missing.isEmpty() && displayCount != DisplayRegistry.getInstance().size()) pruneRestored();
			boolean changed = rebuild;
			if (mc.player.containerMenu == mc.player.inventoryMenu && (rebuild || ticks++ % 10 == 0)) {
				var inventory = mc.player.getInventory();
				for (int i = 0; i < inventory.getContainerSize(); i++)
					changed |= BrowserItems.collectOwned(observed, inventory.getItem(i));
			}
			if (mc.gui.screen() instanceof AbstractContainerScreen<?> screen
					&& screen.getMenu() instanceof ChestMenu menu && menu == mc.player.containerMenu) {
				if (menu != lastMenu || menu.getStateId() != menuState) {
					lastMenu = menu;
					menuState = menu.getStateId();
					changed |= BrowserItems.collectCatalog(observed, screen.getTitle(), menu);
				}
			} else lastMenu = null;
			if (changed) publish(registry);
		}

		private void rebuildBook(Minecraft mc) {
			book.clear();
			var context = SlotDisplayContext.fromLevel(mc.level);
			var registry = DisplayRegistry.getInstance();
			// REI normally imports server packets itself. A resource reload can discard
			// those displays without a second packet. Only supply missing entries then.
			var existing = registered(registry);
			Map<Display, RecipeDisplayEntry> extra = new LinkedHashMap<>();
			int custom = 0, skipped = 0;
			for (var collection : collections) for (var recipe : collection.getRecipes()) {
				try {
					if (!BrowserItems.collectRecipe(book, recipe.display(), context)) continue;
					custom++;
					if (!existing.contains(recipe)) {
						for (var display : registry.tryFillDisplay(recipe.display(), DisplayAdditionReason.RECIPE_MANAGER,
								DisplayAdditionReason.withId(recipe.id()))) extra.put(display, recipe);
					}
				} catch (RuntimeException ex) {
					if (++skipped == 1) OrQol.LOGGER.warn("[ORQoL] REI skipped display {}", recipe.id(), ex);
				}
			}
			missing = Collections.unmodifiableMap(extra);
			OrQol.LOGGER.info("[ORQoL][REI] {} custom recipes, {} items, {} restored displays, {} skipped",
					custom, book.size(), extra.size(), skipped);
		}

		private Set<RecipeDisplayEntry> registered(DisplayRegistry registry) {
			displayCount = registry.size();
			var existing = new HashSet<RecipeDisplayEntry>();
			for (var displays : registry.getAll().values()) for (Display display : displays) {
				if (registry.getDisplayOrigin(display) instanceof RecipeDisplayEntry e) existing.add(e);
			}
			return existing;
		}

		private void pruneRestored() {
			var existing = registered(DisplayRegistry.getInstance());
			var extra = new LinkedHashMap<>(missing);
			extra.values().removeAll(existing);
			missing = Collections.unmodifiableMap(extra);
		}

		private static void remove(EntryRegistry registry, Collection<EntryStack<ItemStack>> entries) {
			if (entries.isEmpty()) return;
			Set<EntryStack<?>> ours = Collections.newSetFromMap(new IdentityHashMap<>());
			ours.addAll(entries);
			registry.removeEntryIf(ours::contains);
		}

		private void publish(EntryRegistry registry) {
			Map<String, ItemStack> wanted = BrowserItems.merge(known, observed, book);
			List<EntryStack<ItemStack>> removed = new ArrayList<>();
			published.entrySet().removeIf(pair -> {
				ItemStack next = wanted.get(pair.getKey());
				if (next != null && ItemStack.isSameItemSameComponents(next, pair.getValue().getValue())) return false;
				removed.add(pair.getValue());
				return true;
			});
			int changes = wanted.size() - published.size();
			// A recipe sync can replace hundreds of icons. Publish that as one ordered
			// batch, reusing unchanged entries and leaving other plugins' entries alone.
			boolean bulk = changes > 32;
			if (bulk) removed.addAll(published.values());
			remove(registry, removed);
			if (changes == 0) return;
			List<EntryStack<ItemStack>> batch = new ArrayList<>();
			for (String key : groups.orderedKeys(wanted.keySet())) {
				var entry = published.get(key);
				if (entry == null) {
					entry = sidebarEntry(key, wanted.get(key));
					published.put(key, entry);
					batch.add(entry);
				} else if (bulk) {
					batch.add(entry);
				} else if (!batch.isEmpty()) {
					// REI 26.3.824 inserts at the anchor's index, before the anchor.
					// Use the next unchanged entry so new icons stay in their families.
					registry.addEntriesAfter(entry, batch);
					batch = new ArrayList<>();
				}
			}
			if (!batch.isEmpty()) registry.addEntries(batch);
			if (bulk) OrQol.LOGGER.info("[ORQoL][REI] {} entries ({} live, {} from recipes)",
					published.size(), observed.size(), book.size());
		}

		private EntryStack<ItemStack> sidebarEntry(String key, ItemStack stack) {
			var entry = EntryStack.of(VanillaEntryTypes.ITEM, stack);
			var group = groups.group(key);
			String id = BrowserGroups.itemId(key);
			boolean placeholder = stack == known.get(key) && stack.is(Items.NAME_TAG);
			entry.tooltip(ignored -> {
				List<Component> info = new ArrayList<>();
				info.add(CatalogCategory.text(group.zh(), group.en()).copy().withColor(0x8bc9ef));
				if (id.startsWith("originrealms:")) info.add(Component.literal(id).withColor(0x888888));
				if (placeholder) info.add(CatalogCategory.text("图标待服务器同步", "Awaiting server icon").copy().withColor(0x999999));
				return info;
			});
			return entry;
		}

		@Override public Optional<List<Display>> getRecipeFor(EntryStack<?> entry) { return find(entry, false); }
		@Override public Optional<List<Display>> getUsageFor(EntryStack<?> entry) { return find(entry, true); }

		private Optional<List<Display>> find(EntryStack<?> entry, boolean uses) {
			if (!(entry.getValue() instanceof ItemStack stack) || !BrowserItems.active()) return Optional.empty();
			List<Display> result = new ArrayList<>();
			for (var display : missing.keySet()) {
				var slots = uses ? display.getInputEntries() : display.getOutputEntries();
				if (slots.stream().anyMatch(slot -> EntryIngredients.testFuzzy(slot, entry))) result.add(display);
			}
			String key = BrowserItems.searchKey(stack);
			if (key != null && key.startsWith("originrealms:") && !BrowserItems.isFinishToken(key)
					&& com.orqol.config.OrqolConfig.get().recipeLookup)
				result.add(new CatalogCategory.Link(stack, uses));
			return result.isEmpty() ? Optional.empty() : Optional.of(result);
		}
	}
}
