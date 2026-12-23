package com.orqol.stash;

import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;

/** Shared on/off gate for the OR Stash feature ports. */
public final class StashGate {
	private StashGate() {
	}

	public static boolean active(boolean toggle) {
		OrqolConfig config = OrqolConfig.get();
		return toggle && config != null && !config.safeMode && OrqolGate.isOriginRealms();
	}
}
