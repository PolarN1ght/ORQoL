package com.orqol.client;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 聊天 AI 翻译的接口设置：端点、模型、API Key，外加说明与操作提示。
 *
 * <p>打开路径：OR+ 设置（{@code /orqol config} 或 O 键）→「AI 接口设置」。
 * 三个输入框直接读写 {@link OrqolConfig} 的字段，点「保存」即写回 config/orqol.json
 * 并清空翻译缓存，下一条玩家发言就会用新配置请求。
 */
public final class ChatAiScreen extends Screen {
	private static final int FIELD_WIDTH = 360;
	private static final int FIELD_HEIGHT = 20;

	/** 顶部说明：这一页是干什么的。 */
	private static final List<String> INTRO = List.of(
		"这里填「聊天 AI 翻译」用的接口。留空 API Key 就不会发任何请求，聊天只走本地词库。",
		"只翻玩家发言与私聊；服务器公告、任务、拍卖等系统消息不翻，也不会发给 AI。");

	/** 每个字段下面的说明。 */
	private static final List<String> HINT_ENDPOINT = List.of(
		"OpenAI 兼容的对话接口地址，默认 DeepSeek；结尾必须是 /chat/completions。");
	private static final List<String> HINT_MODEL = List.of(
		"模型名，需与上面的服务商一致：DeepSeek 用 deepseek-chat，OpenAI 用 gpt-4o-mini 等。");
	private static final List<String> HINT_KEY = List.of(
		"服务商控制台的 API Key，整串粘贴进来；只保存在本机 config/orqol.json，不会上传别处。");

	/** 底部操作提示。 */
	private static final List<String> FOOTER = List.of(
		"怎么拿 Key：DeepSeek 开放平台 → API keys → 创建；其它服务商同理。",
		"填错会怎样：请求失败时保留英文原文并写一行日志，不影响游戏与本地词库翻译。",
		"生效时机：点保存后立刻生效，下一条玩家发言就会用新配置。");

	private final Screen parent;
	private EditBox endpointField;
	private EditBox modelField;
	private EditBox keyField;

	public ChatAiScreen(Screen parent) {
		super(Component.literal("聊天 AI 翻译接口"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		OrqolConfig config = OrqolConfig.get();
		int left = this.width / 2 - FIELD_WIDTH / 2;
		int y = 100;

		this.endpointField = new EditBox(this.font, left, y, FIELD_WIDTH, FIELD_HEIGHT,
			Component.literal("接口地址"));
		this.endpointField.setMaxLength(512);
		this.endpointField.setValue(config.chatAiEndpoint == null ? "" : config.chatAiEndpoint);
		addRenderableWidget(this.endpointField);

		y += 52;
		this.modelField = new EditBox(this.font, left, y, FIELD_WIDTH, FIELD_HEIGHT,
			Component.literal("模型名"));
		this.modelField.setMaxLength(128);
		this.modelField.setValue(config.chatAiModel == null ? "" : config.chatAiModel);
		addRenderableWidget(this.modelField);

		y += 52;
		this.keyField = new EditBox(this.font, left, y, FIELD_WIDTH, FIELD_HEIGHT,
			Component.literal("API Key"));
		this.keyField.setMaxLength(512);
		this.keyField.setValue(config.chatAiApiKey == null ? "" : config.chatAiApiKey);
		addRenderableWidget(this.keyField);

		int buttonY = y + 48;
		addRenderableWidget(Button.builder(Component.literal("保存"), b -> save())
			.bounds(this.width / 2 - 105, buttonY, 100, 20).build());
		addRenderableWidget(Button.builder(Component.literal("取消"), b -> back())
			.bounds(this.width / 2 + 5, buttonY, 100, 20).build());
	}

	private void save() {
		OrqolConfig config = OrqolConfig.get();
		config.chatAiEndpoint = this.endpointField.getValue().trim();
		config.chatAiModel = this.modelField.getValue().trim();
		config.chatAiApiKey = this.keyField.getValue().trim();
		// 填了 Key 就顺手打开「聊天 AI 翻译」，否则用户会以为没生效（之前必须重启才生效）。
		if (config.chatAiApiKey != null && !config.chatAiApiKey.isBlank()) {
			config.chatAiEnabled = true;
		}
		config.save();
		// 热启动：把最新 Key/端点/模型推回 LF 运行期配置，并清掉我们自己的翻译缓存。
		com.orqol.lingua.LinguaPort.refreshChatAiSettings();
		Lang.invalidateTranslationCaches();
		back();
	}

	private void back() {
		Minecraft client = Minecraft.getInstance();
		if (client != null && client.gui != null) {
			client.gui.setScreen(this.parent);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		int centerX = this.width / 2;
		int left = centerX - FIELD_WIDTH / 2;

		graphics.centeredText(this.font, this.title, centerX, 42, 0xFFFFFFFF);
		int y = 60;
		for (String line : INTRO) {
			graphics.text(this.font, line, left, y, 0xFF9FD0FF);
			y += 12;
		}

		int fieldY = 100;
		int labelY = fieldY - 12;
		graphics.text(this.font, "接口地址（OpenAI 兼容 /chat/completions）", left, labelY, 0xFFA0A0A0);
		drawLines(graphics, HINT_ENDPOINT, left, fieldY + FIELD_HEIGHT + 4, 0xFF808080);

		fieldY += 52;
		labelY = fieldY - 12;
		graphics.text(this.font, "模型名", left, labelY, 0xFFA0A0A0);
		drawLines(graphics, HINT_MODEL, left, fieldY + FIELD_HEIGHT + 4, 0xFF808080);

		fieldY += 52;
		labelY = fieldY - 12;
		graphics.text(this.font, "API Key（留空 = 不发请求）", left, labelY, 0xFFA0A0A0);
		drawLines(graphics, HINT_KEY, left, fieldY + FIELD_HEIGHT + 4, 0xFF808080);

		int footerY = this.height - 16 - FOOTER.size() * 12;
		for (String line : FOOTER) {
			graphics.text(this.font, line, left, footerY, 0xFF707070);
			footerY += 12;
		}
	}

	private void drawLines(GuiGraphicsExtractor graphics, List<String> lines, int x, int y, int color) {
		int cursor = y;
		for (String line : lines) {
			graphics.text(this.font, line, x, cursor, color);
			cursor += 11;
		}
	}

	@Override
	public void onClose() {
		back();
	}
}
