package com.orqol.gui;

import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/** Row order, discovery IDs and localized names shared by the video page and its shortcuts. */
public enum VideoEffect {
	FIRST("punchy", "第一人称动画", "Punchy"),
	SHADERS("iris", "光影设置", "Shader Packs..."),
	MOVES("punchy_moves", "第三人称动作", "Punchy Moves"),
	LIGHTS("lambdynlights", "动态光源", "Dynamic Lights"),
	FACES("punchy_expressions", "角色表情", "Punchy! Expressions"),
	CONNECTED("continuity", "连接纹理", "Connected Textures"),
	ARMOR("armor-hider", "盔甲透明", "Zannagh's Armor Hider"),
	ANIMATED("animatica", "动态纹理", "Custom Animations"),
	OUTLINE("hmioutline", "附魔描边", "Glint Outline"),
	MAP("diorama", "小地图显示", "Minimap"),
	BLAST("explosiveenhancement", "爆炸特效", "Explosive Enhancement"),
	FRAMES("vframegen", "帧生成", "Frame generation");

	final String id;
	private final String chinese;
	private final String english;

	VideoEffect(String id, String chinese, String english) {
		this.id = id;
		this.chinese = chinese;
		this.english = english;
	}

	public boolean hasSwitch() { return this != MOVES; }
	public String sprite() { return "effect_" + id; }
	public String label(boolean en) { return en ? english : chinese; }

	public static List<VideoEffect> installed(Predicate<String> loaded) {
		return Arrays.stream(values()).filter(e -> loaded.test(e.id)).toList();
	}
}
