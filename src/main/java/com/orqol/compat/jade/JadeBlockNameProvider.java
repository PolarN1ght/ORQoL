package com.orqol.compat.jade;

import com.orqol.lang.Lang;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IBlockComponentProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.JadeIds;
import snownee.jade.api.config.IPluginConfig;
import snownee.jade.api.theme.IThemeHelper;
import snownee.jade.api.ui.Element;
import snownee.jade.api.ui.JadeUI;

/**
 * Replaces only Jade's title line after its own object-name provider has run. Unknown or ambiguous
 * states are left completely alone so Jade's vanilla fallback remains visible.
 */
final class JadeBlockNameProvider implements IBlockComponentProvider {
	static final Identifier UID = Identifier.fromNamespaceAndPath("orqol", "custom_block_name");
	static final JadeBlockNameProvider INSTANCE = new JadeBlockNameProvider();

	private JadeBlockNameProvider() {
	}

	@Override
	public Identifier getUid() {
		return UID;
	}

	@Override
	public int getDefaultPriority() {
		// Run after Jade's note-block detail (priority 0) so that its fake "Banjo G" line can also
		// be removed; this is still after the core title provider at -10100.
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
	public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
		if (!config.get(UID)) {
			return;
		}
		String name = JadeBlockNames.find(accessor.getBlockState(), accessor.getLevel(), accessor.getPosition());
		if (name == null || name.isEmpty()) {
			return;
		}
		Component title = IThemeHelper.get().title(Component.literal(JadeTitles.display(name, Lang.translationOn())));
		tooltip.replace(JadeIds.CORE_OBJECT_NAME, title);
		// The state's note-block instrument/note is only the encoding of an Origin Realms custom
		// block, not something the player sees or needs. Do not present it as block information.
		tooltip.remove(JadeIds.MC_NOTE_BLOCK);
	}

	@Override
	public Element getIcon(BlockAccessor accessor, IPluginConfig config, Element current) {
		if (!config.get(UID)) {
			return current;
		}
		String name = JadeBlockNames.find(accessor.getBlockState(), accessor.getLevel(), accessor.getPosition());
		if (name == null || name.isEmpty()) {
			return current;
		}
		ItemStack icon = JadeBlockIcons.stackForName(name);
		return icon.isEmpty() ? current : JadeUI.item(icon);
	}
}
