package com.orqol.rei;

import com.orqol.crafting.RecipeLookup;
import me.shedaniel.math.Point;
import me.shedaniel.math.Rectangle;
import me.shedaniel.rei.api.client.REIRuntime;
import me.shedaniel.rei.api.client.gui.Renderer;
import me.shedaniel.rei.api.client.gui.widgets.Widget;
import me.shedaniel.rei.api.client.gui.widgets.Widgets;
import me.shedaniel.rei.api.client.registry.display.DisplayCategory;
import me.shedaniel.rei.api.common.category.CategoryIdentifier;
import me.shedaniel.rei.api.common.display.Display;
import me.shedaniel.rei.api.common.display.DisplaySerializer;
import me.shedaniel.rei.api.common.entry.EntryIngredient;
import me.shedaniel.rei.api.common.entry.EntryStack;
import me.shedaniel.rei.api.common.entry.type.VanillaEntryTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Optional;

/** A manual link to server-only acquisition methods, never presented as a crafting grid. */
final class CatalogCategory implements DisplayCategory<CatalogCategory.Link> {
	private static final CategoryIdentifier<Link> ID = CategoryIdentifier.of("orqol", "catalog");

	record Link(ItemStack stack, boolean uses) implements Display {
		@Override public CategoryIdentifier<Link> getCategoryIdentifier() { return ID; }
		@Override public List<EntryIngredient> getInputEntries() { return List.of(); }
		@Override public List<EntryIngredient> getOutputEntries() { return List.of(); }
		@Override public Optional<Identifier> getDisplayLocation() { return Optional.empty(); }
		@Override public DisplaySerializer<?> getSerializer() { return null; }
	}

	@Override public CategoryIdentifier<Link> getCategoryIdentifier() { return ID; }
	@Override public Component getTitle() { return text("起源图鉴", "Origin Catalog"); }
	@Override public Renderer getIcon() { return EntryStack.of(VanillaEntryTypes.ITEM, new ItemStack(Items.KNOWLEDGE_BOOK)); }
	@Override public int getDisplayHeight() { return 51; }

	@Override public List<Widget> setupDisplay(Link link, Rectangle bounds) {
		var previous = REIRuntime.getInstance().getPreviousContainerScreen();
		return List.of(Widgets.createRecipeBase(bounds),
				Widgets.createLabel(new Point(bounds.getCenterX(), bounds.y + 7), text("向服务器查询更多信息", "Search server catalog")).color(0xff444444, 0xffdddddd).noShadow(),
				Widgets.createSlot(new Point(bounds.x + 10, bounds.y + 24)).entry(EntryStack.of(VanillaEntryTypes.ITEM, link.stack())),
				Widgets.createButton(new Rectangle(bounds.x + 33, bounds.y + 22, bounds.width - 41, 20),
						link.uses() ? text("查询图鉴用途", "Look up uses") : text("查询图鉴配方", "Look up recipes"))
					.enabled(previous != null)
					.onClick(button -> RecipeLookup.fromBrowser(link.stack(), link.uses(), previous)));
	}

	static Component text(String zh, String en) {
		return Component.literal(com.orqol.lang.Lang.translationOn() ? zh : en);
	}
}
