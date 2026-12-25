package com.orqol.gui;

import net.minecraft.world.item.ItemStack;

import java.util.function.IntFunction;

/** 选品和鼠标拿取只持有副本。原格发生变化时，旧总价不能套到新的一组物品上。 */
final class ListingSelection {
	enum Change { NONE, COUNT, REPLACED }
	private final IntFunction<ItemStack> source;
	final ListingPrice price = new ListingPrice();
	private int selectedFrom = -1, carriedFrom = -1;
	private ItemStack selected = ItemStack.EMPTY, carried = ItemStack.EMPTY;

	ListingSelection(IntFunction<ItemStack> source) {
		this.source = source;
	}

	ItemStack selected() { return selected; }
	ItemStack carried() { return carried; }
	int selectedFrom() { return selectedFrom; }
	int carriedFrom() { return carriedFrom; }
	boolean ready() { return !selected.isEmpty() && carried.isEmpty() && price.amount() > 0; }

	void pick(int index, boolean quick) {
		if (index < 0 || index >= 36 || index == selectedFrom || !carried.isEmpty()) return;
		ItemStack stack = source.apply(index);
		if (stack.isEmpty()) return;
		carried = stack.copy();
		carriedFrom = index;
		if (quick) place();
	}

	void place() {
		if (!carried.isEmpty()) {
			if (!selected.isEmpty()) price.clear();
			selected = carried;
			selectedFrom = carriedFrom;
			putBack();
		} else if (!selected.isEmpty()) {
			carried = selected;
			carriedFrom = selectedFrom;
			clearSelected();
		}
	}

	void putBack() {
		carried = ItemStack.EMPTY;
		carriedFrom = -1;
	}

	/** Shift 左键撤回选品。原格只在绘制时被隐藏，不能往真实背包写入副本。 */
	boolean returnSelected() {
		if (selectedFrom < 0) return false;
		clearSelected();
		return true;
	}

	private void clearSelected() {
		selected = ItemStack.EMPTY;
		selectedFrom = -1;
		price.clear();
	}

	Change refresh() {
		Change change = Change.NONE;
		if (carriedFrom >= 0 && !ItemStack.matches(carried, source.apply(carriedFrom))) {
			putBack();
			price.clear();
			change = Change.REPLACED;
		}
		if (selectedFrom >= 0) {
			ItemStack current = source.apply(selectedFrom);
			if (current.isEmpty() || !ItemStack.isSameItemSameComponents(current, selected)) {
				clearSelected();
				return Change.REPLACED;
			}
			if (current.getCount() != selected.getCount()) {
				selected = current.copy();
				price.clear();
				return Change.COUNT;
			}
		}
		return change;
	}
}
