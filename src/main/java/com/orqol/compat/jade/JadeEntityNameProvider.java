package com.orqol.compat.jade;

import com.orqol.lang.Lang;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import snownee.jade.api.EntityAccessor;
import snownee.jade.api.IEntityComponentProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.JadeIds;
import snownee.jade.api.config.IPluginConfig;
import snownee.jade.api.ui.Element;
import snownee.jade.api.ui.JadeUI;
import snownee.jade.api.theme.IThemeHelper;
import net.minecraft.world.item.ItemStack;

/**
 * Replaces the name of the visible proxy of an Origin Realms packet-built mob. Only an
 * unambiguous match from the item display body parts is accepted.
 */
final class JadeEntityNameProvider implements IEntityComponentProvider {
	static final Identifier UID = Identifier.fromNamespaceAndPath("orqol", "custom_entity_name");
	static final JadeEntityNameProvider INSTANCE = new JadeEntityNameProvider();

	private JadeEntityNameProvider() {
	}

	@Override
	public Identifier getUid() {
		return UID;
	}

	@Override
	public int getDefaultPriority() {
		return 10000;
	}

	@Override
	public boolean isRequired() {
		return false;
	}

	@Override
	public boolean enabledByDefault() {
		return true;
	}

	@Override
	public void appendTooltip(ITooltip tooltip, EntityAccessor accessor, IPluginConfig config) {
		if (!config.get(UID) || !com.orqol.blocks.OrqolGate.isOriginRealms()) {
			return;
		}
		Entity entity = accessor.getRawEntity();
		String species = JadeEntityNames.resolveCached(entity);
		if (species != null && !species.isEmpty()) {
			tooltip.replace(JadeIds.CORE_OBJECT_NAME,
				IThemeHelper.get().title(Component.literal(JadeEntityNames.displayName(species))));
			// Jade's ITooltip has no setter, but the live implementation is snownee.jade.impl.Tooltip.
			// Clear the icon slot instead of leaving a part item (or the ArmorStand icon) in place.
			if (tooltip instanceof snownee.jade.impl.Tooltip concreteTooltip) {
				concreteTooltip.setIcon(null);
			}
			if (entity instanceof Display.ItemDisplay) {
				tooltip.remove(JadeIds.MC_ITEM_DISPLAY);
				tooltip.remove(JadeIds.MC_ITEM_TOOLTIP);
			} else if (entity instanceof ArmorStand) {
				tooltip.remove(JadeIds.MC_ARMOR_STAND);
			}
			return;
		}
		String furniture = JadeFurnitureNames.resolveCached(entity);
		if (furniture != null && !furniture.isEmpty()) {
			tooltip.replace(JadeIds.CORE_OBJECT_NAME,
				IThemeHelper.get().title(Component.literal(JadeTitles.display(furniture, Lang.translationOn()))));
			if (entity instanceof Display.ItemDisplay) {
				tooltip.remove(JadeIds.MC_ITEM_DISPLAY);
				tooltip.remove(JadeIds.MC_ITEM_TOOLTIP);
			}
		}
	}

	@Override
	public Element getIcon(EntityAccessor accessor, IPluginConfig config, Element currentIcon) {
		if (!config.get(UID) || !com.orqol.blocks.OrqolGate.isOriginRealms()) {
			return currentIcon;
		}
		Entity raw = accessor.getRawEntity();
		// Custom creatures use vanilla Jade's normal entity presentation: no replacement
		// icon (a random body-part item was misleading). Health remains visible whenever the
		// actual target is a LivingEntity; Interaction/ItemDisplay proxies have no health data.
		if (JadeEntityNames.resolveCached(raw) != null) {
			return currentIcon;
		}
		String furniture = JadeFurnitureNames.resolveCached(raw);
		if (furniture == null) {
			return currentIcon;
		}
		ItemStack stack = JadeBlockIcons.stackForName(furniture);
		return stack.isEmpty() ? currentIcon : JadeUI.item(stack);
	}
}
