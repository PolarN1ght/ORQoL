package com.orqol.client;

import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/** 一笔挂单只认这一次选中的源格和目标格。两次命令及重新进拍卖行各隔 22 tick。 */
record AuctionHandoff(int source, int target, ItemStack expected) {
	enum Step { WAIT, EQUIP, SEND, REOPEN, ABORT }

	static AuctionHandoff plan(int index, ItemStack expected, Container inventory, int selected) {
		if (index < 9) return new AuctionHandoff(index, index, expected);
		for (int i = 0; i < 9; i++) {
			if (inventory.getItem(i).isEmpty()) return new AuctionHandoff(index, i, expected);
		}
		return new AuctionHandoff(index, selected, expected);
	}

	Step step(int tick, Container inventory, int selected) {
		return switch (tick) {
			case 3 -> ItemStack.matches(inventory.getItem(source), expected) ? Step.EQUIP : Step.ABORT;
			case 6, 28 -> {
				if (selected != target) yield Step.ABORT;
				ItemStack hand = inventory.getItem(selected);
				// 第二次确认前服务器可能已收走物品。只兼容空手，不能拿别的物品确认。
				boolean match = ItemStack.matches(hand, expected) || (tick == 28 && hand.isEmpty());
				yield match ? Step.SEND : Step.ABORT;
			}
			case 50 -> Step.REOPEN;
			default -> Step.WAIT;
		};
	}
}
