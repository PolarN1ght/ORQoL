package com.orqol.gui;

import java.util.regex.Pattern;

/** 只从请求句式解析发起人，不从聊天标记、头衔或队伍名称猜测。 */
record Invitation(String title, String sender, String description, String accept, long expiresAt) {
	static final int LIFETIME_MS = 20_000;
	private static final String NAME = "(?<![a-zA-Z0-9_])([a-zA-Z0-9_]{2,16})(?![a-zA-Z0-9_])";
	private static final Pattern SUBJECT = Pattern.compile("(?i)" + NAME
		+ "(?:\\s+(?:is requesting|is asking|has requested|has invited|has sent|invited|invites?|"
		+ "wants|sent|requests|requested|asked|added)\\b|\\s*(?:向你|邀请你|想与|想加|申请传送|请求传送|请求你|添加你))");
	private static final Pattern SOURCE = Pattern.compile("(?i)(?:\\bfrom\\b|\\bby\\b|来自)\\s*[:：]?\\s*" + NAME);

	static String senderOf(String raw) {
		if (raw == null) return "";
		String message = raw.replaceAll("§.", "").replaceAll("\\[[^\\]]*\\]", " ").strip();
		var source = SOURCE.matcher(message);
		if (source.find()) return source.group(1);
		var subject = SUBJECT.matcher(message);
		return subject.find() ? subject.group(1) : "";
	}

	long remaining(long now) { return Math.clamp(expiresAt - now, 0L, (long) LIFETIME_MS); }
	int seconds(long now) { return (int) ((remaining(now) + 999) / 1000); }
	int progress(int width, long now) { return (int) ((width * remaining(now) + LIFETIME_MS - 1) / LIFETIME_MS); }

	enum Action { NONE, IGNORE, ACCEPT }

	Action action(DialogLayout.Request layout, double x, double y, int button, long now) {
		if (!MouseButtons.isLeft(button) || remaining(now) == 0) return Action.NONE;
		if (layout.ignore().contains(x, y)) return Action.IGNORE;
		return layout.accept().contains(x, y) ? Action.ACCEPT : Action.NONE;
	}
}
