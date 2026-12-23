package com.orqol.client;

/** O-key menu layout. Both settings pages share the compact option names. */
record ConfigPageLayout(int columns, int rows, int buttonWidth, int top) {
	static final int GAP = 4;
	static final int STEP = 20 + GAP;

	static ConfigPageLayout fit(int width, int height) {
		int columns = width >= 474 ? 3 : 2;
		int buttonWidth = Math.min(176, (width - 16 - (columns - 1) * GAP) / columns);
		int top = height >= 288 ? 40 : 32;
		int rows = Math.clamp((height - 56 - top) / STEP, 1, 8);
		return new ConfigPageLayout(columns, rows, buttonWidth, top);
	}

	int pageSize() {
		return columns * rows;
	}

	int width() {
		return columns * buttonWidth + (columns - 1) * GAP;
	}

	static String shortName(String name) {
		return switch (name) {
			case "主城性能模式（展示物视距/阴影）" -> "主城优化模式";
			case "Discord 状态（需 App ID）" -> "Discord 状态";
			case "OR+ 连接/断开界面" -> "OR+ 连接界面";
			case "屏蔽 Genie 广告和提示音" -> "屏蔽 Genie 广告";
			case "服务器资源包顺序记忆" -> "记忆资源包顺序";
			case "自定义方块中键选取" -> "中键选自定义方块";
			default -> name;
		};
	}
}
