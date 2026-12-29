package com.orqol.keys;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;

/** Default to vanilla's unbound key and accept legacy negative codes from options.txt. */
final class UnboundKeyMapping extends KeyMapping {
	UnboundKeyMapping(String name) {
		super(name, InputConstants.Type.KEYBOARD, InputConstants.UNKNOWN.getValue(), KeyCategories.main());
	}

	@Override
	public void setKey(InputConstants.Key key) {
		// 26.3 parses key.keyboard.-1 as a distinct key. Normalize it as Options loads the binding.
		super.setKey("key.keyboard.-1".equals(key.getName()) ? InputConstants.UNKNOWN : key);
	}
}
