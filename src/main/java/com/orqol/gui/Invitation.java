package com.orqol.gui;

import java.util.ArrayDeque;
import java.util.regex.Pattern;

/** 只从请求句式解析发起人，不从聊天标记、头衔或队伍名称猜测。 */
record Invitation(String title, String sender, String description, String accept, long expiresAt) {
	static final int LIFETIME_MS = 20_000;
	private static final Pattern LIMIT = Pattern.compile("(?i)(\\d{1,4})\\s*(?:seconds? to accept|秒内接受)");
	private static final String NAME = "(?<![a-zA-Z0-9_])([a-zA-Z0-9_]{2,16})(?![a-zA-Z0-9_])";
	private static final Pattern SUBJECT = Pattern.compile("(?i)" + NAME
		+ "(?:\\s+(?:is requesting|is asking|would like|has requested|has invited|has sent|invited|invites?|"
		+ "wants|sent|requests|requested|asked|added)\\b|\\s*(?:向你|邀请你|想与|想传送|想加|申请传送|请求传送|请求你|添加你))");
	private static final Pattern SOURCE = Pattern.compile("(?i)(?:\\bfrom\\b|\\bby\\b|来自)\\s*[:：]?\\s*" + NAME);

	static String senderOf(String raw) {
		if (raw == null) return "";
		String message = raw.replaceAll("§.", "").replaceAll("\\[[^\\]]*\\]", " ").strip();
		var source = SOURCE.matcher(message);
		if (source.find()) return source.group(1);
		var subject = SUBJECT.matcher(message);
		return subject.find() ? subject.group(1) : "";
	}

	/** 先按到达时间和服务器期限排队，真正绘制时才开始本地 20 秒倒计时。 */
	static Invitation received(String title, String raw, String description, String command, long now) {
		var limit = LIMIT.matcher(raw);
		int seconds = limit.find() ? Math.min(60, Integer.parseInt(limit.group(1))) : 60;
		return new Invitation(title, senderOf(raw), description, command, now + seconds * 1000L);
	}

	static final class Queue {
		private final ArrayDeque<Invitation> waiting = new ArrayDeque<>();
		private Invitation shown;

		boolean offer(Invitation request) {
			if (size() >= 32) return false;
			waiting.addLast(request);
			return true;
		}

		int size() { return waiting.size() + (shown == null ? 0 : 1); }
		Invitation current() { return shown; }

		Invitation display(long now) {
			if (shown == null && !waiting.isEmpty()) {
				Invitation next = waiting.getFirst();
				if (next.expiresAt <= now) return null; // 交给 tick 收起并提示
				waiting.removeFirst();
				shown = new Invitation(next.title, next.sender, next.description, next.accept,
					Math.min(next.expiresAt, now + LIFETIME_MS));
			}
			return shown;
		}

		Invitation expire(long now) {
			Invitation expired = shown != null && shown.expiresAt <= now ? dismiss() : null;
			// 不同邀请的期限不同，后到的可能先过期。同批只报一条提示。
			for (var it = waiting.iterator(); it.hasNext();) {
				Invitation pending = it.next();
				if (pending.expiresAt > now) continue;
				if (expired == null) expired = pending;
				it.remove();
			}
			return expired;
		}

		Invitation dismiss() {
			Invitation previous = shown;
			shown = null;
			return previous;
		}

		void clear() {
			shown = null;
			waiting.clear();
		}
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
