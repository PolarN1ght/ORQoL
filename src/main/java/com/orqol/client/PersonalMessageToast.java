package com.orqol.client;

import com.orqol.config.OrqolConfig;
import com.orqol.gui.MenuText;
import com.orqol.gui.RequestConfirmScreen;
import com.orqol.mixin.FramerateLimitTrackerAccessor;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.network.chat.Component;

/** 复用原版通知槽、进出动画和辅助功能时长。只合并计数，不缓存聊天正文。 */
final class PersonalMessageToast extends SystemToast {
	private static PersonalMessageToast current;
	private final State state;

	private PersonalMessageToast(State state) {
		super(new SystemToastId(5000L), state.title(MenuText.english()), hint());
		this.state = state;
	}

	static void receive(ToastManager manager, boolean mention) {
		if (current == null || manager.getToast(PersonalMessageToast.class, current.getToken()) != current) {
			State state = new State();
			state.add(mention);
			current = new PersonalMessageToast(state);
			manager.addToast(current);
		} else {
			current.state.add(mention);
			current.reset(current.state.title(MenuText.english()), hint());
		}
	}

	private static Component hint() {
		return Component.literal(MenuText.pick("有人正在找你（点击聊天栏查看）", "Check your chat"));
	}

	static void clear() {
		if (current != null) current.forceHide();
		current = null;
	}

	@Override
	public void update(ToastManager manager, long visibleFor) {
		var mc = manager.getMinecraft();
		if (current != this || mc.player == null || !OrqolConfig.get().interactionAlerts) {
			forceHide();
		}
		boolean ready = mc.isWindowActive() && !mc.gui.hud.isHidden() && mc.gui.overlay() == null
			&& !RequestConfirmScreen.isPausedScreen(mc.gui.screen());
		long input = ((FramerateLimitTrackerAccessor) mc.getFramerateLimitTracker()).orqol$latestInputTime();
		super.update(manager, state.age(visibleFor, input, ready));
		if (getWantedVisibility() == Visibility.HIDE && current == this) current = null;
	}

	static final class State {
		private int mentions;
		private int messages;
		private long inputAtArrival = -1;
		private long readingSince = -1;
		private long lastUpdate = -1;

		void add(boolean mention) {
			if (mention) mentions++;
			else messages++;
			inputAtArrival = readingSince = -1;
		}

		Component title(boolean english) {
			String at = mentions == 0 ? "" : (english ? "Mentions" : "有人 @ 你") + " ×" + mentions;
			String dm = messages == 0 ? "" : (english ? "DMs" : "私聊消息") + " ×" + messages;
			return Component.literal(at + (at.isEmpty() || dm.isEmpty() ? "" : "  ") + dm);
		}

		/** 不把排队、进场动画、后台、暂停或长时间停止绘制算作阅读时间。 */
		long age(long visibleFor, long input, boolean ready) {
			boolean gap = lastUpdate >= 0 && visibleFor - lastUpdate > 2000;
			lastUpdate = visibleFor;
			if (!ready || inputAtArrival < 0 || visibleFor <= 0 || gap) {
				inputAtArrival = input;
				readingSince = -1;
			} else if (readingSince < 0 && input > inputAtArrival) {
				readingSince = visibleFor;
			}
			return readingSince < 0 ? 0 : Math.max(0, visibleFor - readingSince);
		}
	}
}
