package com.orqol.keys;

import com.orqol.OrQol;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

/**
 * Single owner of the shared "ORQoL" key-bind category.
 *
 * <p>{@link KeyMapping.Category#register} throws {@code IllegalArgumentException: Category ... is
 * already registered} when called twice with the same id, so every class that adds a binding must go
 * through here instead of registering its own.
 */
public final class KeyCategories {
	private static final Identifier MAIN_ID = Identifier.fromNamespaceAndPath(OrQol.MOD_ID, "main");
	private static KeyMapping.Category main;

	private KeyCategories() {
	}

	public static synchronized KeyMapping.Category main() {
		if (main == null) {
			main = KeyMapping.Category.register(MAIN_ID);
		}
		return main;
	}
}
