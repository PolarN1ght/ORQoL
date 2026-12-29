package com.orqol.compat.projection;

import com.orqol.blocks.MiningMaterials;
import com.orqol.compat.jade.JadeBlockNames;
import com.orqol.compat.jade.ProjectionMaterials;
import com.orqol.crafting.BrowserItems;
import java.util.function.IntPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** BuildPrint's break helpers normally rank tools for the vanilla carrier. */
public enum BuildPrintBreakTool {
	PICKAXE(ItemTags.PICKAXES,Blocks.STONE.defaultBlockState(),"orqol.buildprint.need_pickaxe"),
	SHOVEL(ItemTags.SHOVELS,Blocks.SNOW_BLOCK.defaultBlockState(),"orqol.buildprint.need_shovel");

	private final TagKey<Item> tools;
	private final BlockState reference;
	private final String missing;

	BuildPrintBreakTool(TagKey<Item> tools,BlockState reference,String missing) {
		this.tools=tools;
		this.reference=reference;
		this.missing=missing;
	}

	public static BuildPrintBreakTool forState(BlockState state) {
		if (state==null || !BrowserItems.active() || !BuildPrintOptions.blocks()) return null;
		String id=ProjectionMaterials.id(state);
		if (id!=null) return switch (id) {
			case "originrealms:packed_snow", "originrealms:packed_snow_bricks" -> SHOVEL;
			default -> PICKAXE;
		};
		// The model can be known even when no inventory item could be resolved.
		String model=JadeBlockNames.noteModel(state);
		if ("originrealms:block/misc_blocks/ice/packed_snow".equals(model)
			|| "originrealms:block/misc_blocks/ice/snow_bricks".equals(model)) return SHOVEL;
		return model!=null || MiningMaterials.reference(state)!=null ? PICKAXE : null;
	}

	private boolean matches(ItemStack tool) {
		return !tool.isEmpty() && !tool.isBroken() && tool.is(tools);
	}

	// For manual removal prefer the hotbar, then Silk Touch as in BreakRank.
	// The host's fastest-tool query compares speed across all 36 slots.
	public int choose(Inventory inv,boolean manual,Holder<Enchantment> silk,Holder<Enchantment> efficiency,
			IntPredicate wearingOut) {
		int best=-1;
		boolean bestSilk=false;
		float bestSpeed=0;
		try {
			for (int slot=0;slot<36;slot++) {
				if (manual && slot==9 && best>=0) break;
				var tool=inv.getItem(slot);
				if (!matches(tool) || !ProjectionPlacement.usable(inv,slot,true) || wearingOut.test(slot)) continue;
				var enchants=tool.getEnchantments();
				boolean gentle=silk!=null && enchants.getLevel(silk)>0;
				float speed=tool.getDestroySpeed(reference);
				int level=efficiency==null ? 0 : enchants.getLevel(efficiency);
				if (speed>1 && level>0) speed+=level*level+1;
				if (best<0 || (gentle!=bestSilk ? gentle : speed>bestSpeed ||
						speed==bestSpeed && slot==inv.getSelectedSlot())) {
					best=slot;
					bestSilk=gentle;
					bestSpeed=speed;
				}
			}
		} catch (ReflectiveOperationException | LinkageError e) {return -1;}
		return best;
	}

	public boolean equip(Minecraft mc,int slot) {
		var player=mc.player;
		if (slot<0) {
			ProjectionPlacement.hint(player,Component.translatable(missing).getString());
			return false;
		}
		if (player.containerMenu!=player.inventoryMenu || !player.inventoryMenu.getCarried().isEmpty()) return false;
		try {
			var chosen=player.getInventory().getItem(slot);
			return ProjectionPlacement.hold(mc,slot,true) && matches(player.getMainHandItem())
				&& ItemStack.isSameItemSameComponents(chosen,player.getMainHandItem());
		} catch (ReflectiveOperationException | LinkageError e) {return false;}
	}
}
