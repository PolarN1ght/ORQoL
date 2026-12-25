package com.orqol;

import com.orqol.gui.BeyondSettingsAccessibilityLayout;
import com.orqol.gui.BeyondSettingsAudioLayout;
import com.orqol.gui.BeyondSettingsControlsLayout;
import com.orqol.gui.BeyondSettingsLayout;
import com.orqol.gui.BeyondSettingsLayout.Box;
import com.orqol.gui.BeyondSettingsOrbLayout;
import com.orqol.gui.BeyondSettingsLayout.Layout;
import com.orqol.gui.BeyondSettingsLayout.Tab;
import com.orqol.gui.BeyondSettingsLayout.TabBox;
import com.orqol.gui.BeyondSettingsVideoLayout;
import com.orqol.gui.VideoEffect;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.ArrayList;
import com.orqol.gui.BeyondSettingsLayout.Field;

/** Beyond game_settings 外壳与 Chat / Video / Music / Accessibility / Controls / OR+ 页的纯布局/素材自测。 */
public final class BeyondSettingsSelfTest {
	private static int checks;
	private static int failures;

	public static void main(String[] args) {
		baseLayout();
		tabs();
		chatControls();
		videoPage();
		audioPage();
		accessibilityPage();
		controlsPage();
		orbPage();
		orbLabels();
		scaling();
		resources();
		cards();
		effectsAndEnglish();
		end();
	}

	private static void effectsAndEnglish() {
		var effects = VideoEffect.values();
		expect("no optional mods", VideoEffect.installed(id -> false).isEmpty());
		expect("shader only", VideoEffect.installed("iris"::equals).equals(List.of(VideoEffect.SHADERS)));
		expect("compact in menu order", VideoEffect.installed(java.util.Set.of("vframegen", "punchy_moves", "diorama")::contains)
			.equals(List.of(VideoEffect.MOVES, VideoEffect.MAP, VideoEffect.FRAMES)));
		expect("all integration IDs", effects.length == 12 && VideoEffect.installed(id -> true)
			.stream().filter(VideoEffect::hasSwitch).count() == 11 && !VideoEffect.MOVES.hasSwitch());
		for (boolean en : List.of(false, true)) for (int width : new int[]{320, 480, 640, 853, 1280, 1920}) {
			int height = width * 9 / 16;
			var panel = BeyondSettingsLayout.compute(width, height, en).rightPanel();
			var shaders = BeyondSettingsVideoLayout.shortcut(width, height, true, en);
			var extras = BeyondSettingsVideoLayout.shortcut(width, height, false, en);
			expect("shortcut row " + width, shaders.right() <= extras.x() && extras.right() < panel.right()
				&& shaders.bottom() <= BeyondSettingsVideoLayout.compute(width, height, en).resourcePacks().y());
			boolean compact = true;
			for (int mask = 0; mask < (1 << effects.length); mask++) {
				int index = 0;
				for (var effect : effects) {
					if ((mask & (1 << effect.ordinal())) == 0) continue;
					var row = BeyondSettingsVideoLayout.effectRow(width, height, index, effect.hasSwitch(), en);
					var last = row.toggle() == null ? row.card() : row.toggle();
					compact &= (row.toggle() != null) == effect.hasSwitch() && row.card().x() > panel.x()
						&& row.card().bottom() < panel.bottom() && last.right() < panel.right()
						&& (row.toggle() == null || row.card().right() < row.toggle().x())
						&& (index % 2 != 0 || last.right() < BeyondSettingsVideoLayout.effectRow(width, height, index + 1, true, en).card().x());
					index++;
				}
			}
			expect("all subsets fit " + width, compact);
		}
		for (var effect : effects) {
			var bounds = BeyondSettingsVideoLayout.effectRow(1280, 720, effect.ordinal(), effect.hasSwitch());
			detail(effect.sprite(), bounds.card(),
				BeyondSettingsVideoLayout.effectRow(1280, 720, effect.ordinal(), effect.hasSwitch(), true).card());
		}
		detail("shaders", BeyondSettingsVideoLayout.shortcut(1280, 720, true),
			BeyondSettingsVideoLayout.shortcut(1280, 720, true, true));
		detail("effects", BeyondSettingsVideoLayout.shortcut(1280, 720, false),
			BeyondSettingsVideoLayout.shortcut(1280, 720, false, true));
		checkHomeGrid(true);
		checkHomeGrid(false);
		for (String key : List.of("resume", "settings", "quit")) card("en/pause/" + key, 216, 48);
		for (String key : List.of("multiplayer", "origin", "single")) card("en/title/" + key, 320, 92);
		for (String key : List.of("mods", "settings", "community", "quit")) card("en/title/" + key, 74, 40);
	}

	private static void baseLayout() {
		Layout layout = BeyondSettingsLayout.compute(640, 360);
		expect("base scale", Math.abs(layout.scale() - 1.0F) < 1.0E-6F);
		expectBox("left panel", layout.leftPanel(), 98, 63, 133, 233);
		expectBox("right panel", layout.rightPanel(), 240, 63, 302, 233);
		expectBox("settings header", layout.headerSettings(), 109, 75, 111, 13);
		expectBox("chat header", layout.headerPage(), 251, 75, 280, 13);
		expectBox("change language", layout.changeLanguage(), 251, 93, 280, 20);
		expectBox("back", layout.back(), 109, 266, 88, 19);
		expect("panel gap", layout.rightPanel().x() - (layout.leftPanel().x() + layout.leftPanel().width()) == 9);
		expect("visible header inside left panel", layout.headerSettings().y() > layout.leftPanel().y());
	}

	private static void tabs() {
		Layout layout = BeyondSettingsLayout.compute(640, 360);
		List<TabBox> tabs = layout.tabs();
		expect("tab count", tabs.size() == 7);
		Tab[] order = {Tab.VIDEO, Tab.MUSIC, Tab.CONTROLS, Tab.CHAT, Tab.ACCESSIBILITY, Tab.ORB, Tab.MODS};
		for (int i = 0; i < order.length; i++) {
			TabBox tab = tabs.get(i);
			expect("tab order " + i, tab.tab() == order[i]);
			expectBox("tab " + tab.tab(), tab.box(), 109, 95 + i * 21, 111, 17);
			expect("tab icon " + tab.tab(), !tab.tab().icon().isBlank());
			expect("tab active icon " + tab.tab(), tab.tab().activeIcon().endsWith("_active"));
			expect("tab narration " + tab.tab(), !tab.tab().narration().isBlank());
			if (tab.tab() == Tab.ORB) {
				expect("OR+ tab narration", "OR+ 设置".equals(tab.tab().narration()));
			}
			if (i > 0) {
				TabBox previous = tabs.get(i - 1);
				expect("tab gap " + i,
					tab.box().y() - (previous.box().y() + previous.box().height()) == 4);
			}
		}
	}

	private static void chatControls() {
		Layout p = BeyondSettingsLayout.compute(640, 360);
		expectBox("chat switch", p.chatVisibility().control(), 314, 121, 23, 12);
		expectBox("chat slider", p.chatOpacity().control(), 383, 160, 148, 12);
		expectBox("last value", p.unfocusedHeight().value(), 325, 272, 50, 12);
	}

	private static void videoPage() {
		var page = BeyondSettingsVideoLayout.compute(640, 360);
		expectBox("video header button", page.resourcePacks(), 249, 93, 92, 23);
		expectBox("fps value", page.maxFramerate().value(), 325, 173, 50, 12);
		expectBox("fps slider", page.maxFramerate().control(), 383, 173, 148, 12);
		expectBox("video fast", page.fast(), 247, 205, 95, 23);
		expectBox("video fancy", page.fancy(), 343, 205, 95, 23);
		expectBox("video fabulous", page.fabulous(), 439, 205, 95, 23);
		expectBox("pause shade", page.pauseShade().control(), 383, 273, 148, 12);
		expect("render distance label", BeyondSettingsVideoLayout.renderDistanceText(16).equals("16 区块"));
		expect("simulation distance label",
			BeyondSettingsVideoLayout.simulationDistanceText(12).equals("12 区块"));
		expect("max fps unlimited", BeyondSettingsVideoLayout.maxFramerateText(260).equals("无限制"));
		expect("max fps numeric", BeyondSettingsVideoLayout.maxFramerateText(120).equals("120 帧/秒"));
		expect("shade off", BeyondSettingsVideoLayout.pauseShadeText(0).equals("关闭"));
		expect("shade numeric", BeyondSettingsVideoLayout.pauseShadeText(5).equals("5 / 10"));
		expect("fov normal", BeyondSettingsVideoLayout.fovText(70).equals("正常"));
		expect("fov quake", BeyondSettingsVideoLayout.fovText(110).equals("雷神之锤"));
		expect("fov quake threshold", BeyondSettingsVideoLayout.fovText(108).equals("雷神之锤"));
		expect("fov below threshold", BeyondSettingsVideoLayout.fovText(107).equals("107"));
		expect("fov numeric", BeyondSettingsVideoLayout.fovText(90).equals("90"));
		expect("fov minimum label", BeyondSettingsVideoLayout.fovText(30).equals("30"));
		expect("fov slider min", Math.abs(BeyondSettingsVideoLayout.fovSliderValue(30) + 1.0D) < 1.0E-9D);
		expect("fov slider default", Math.abs(BeyondSettingsVideoLayout.fovSliderValue(70)) < 1.0E-9D);
		expect("fov slider max", Math.abs(BeyondSettingsVideoLayout.fovSliderValue(110) - 1.0D) < 1.0E-9D);
		expect("fov slider half", Math.abs(BeyondSettingsVideoLayout.fovSliderValue(90) - 0.5D) < 1.0E-9D);
		expect("fov from slider min", BeyondSettingsVideoLayout.fovDegreesFromSlider(-1.0D) == 30);
		expect("fov from slider default", BeyondSettingsVideoLayout.fovDegreesFromSlider(0.0D) == 70);
		expect("fov from slider max", BeyondSettingsVideoLayout.fovDegreesFromSlider(1.0D) == 110);
		expect("fov from slider half", BeyondSettingsVideoLayout.fovDegreesFromSlider(0.5D) == 90);
		expect("fov from slider clamp low", BeyondSettingsVideoLayout.fovDegreesFromSlider(-9.0D) == 30);
		expect("fov from slider clamp high", BeyondSettingsVideoLayout.fovDegreesFromSlider(9.0D) == 110);
	}

	private static void audioPage() {
		var page = BeyondSettingsAudioLayout.compute(640, 360);
		expectBox("master volume", page.master().control(), 349, 93, 182, 12);
		expectBox("ui volume", page.ui().control(), 349, 247, 182, 12);
		expectBox("more audio", page.moreSoundOptions(), 435, 267, 96, 18);
		expect("audio volume zero", BeyondSettingsAudioLayout.volumeText(0.0D).equals("0%"));
		expect("audio volume quarter", BeyondSettingsAudioLayout.volumeText(0.25D).equals("25%"));
		expect("audio volume third", BeyondSettingsAudioLayout.volumeText(0.333D).equals("33%"));
		expect("audio volume full", BeyondSettingsAudioLayout.volumeText(1.0D).equals("100%"));
	}

	private static void accessibilityPage() {
		var page = BeyondSettingsAccessibilityLayout.compute(640, 360);
		expectBox("distortion", page.distortionEffects().control(), 383, 100, 148, 12);
		expectBox("glint speed", page.glintSpeed().control(), 383, 225, 148, 12);
		expect("accessibility percent zero",
			BeyondSettingsAccessibilityLayout.percentageText(0.0D).equals("0%"));
		expect("accessibility percent quarter",
			BeyondSettingsAccessibilityLayout.percentageText(0.25D).equals("25%"));
		expect("accessibility percent third",
			BeyondSettingsAccessibilityLayout.percentageText(0.333D).equals("33%"));
		expect("accessibility percent full",
			BeyondSettingsAccessibilityLayout.percentageText(1.0D).equals("100%"));
	}

	private static void controlsPage() {
		var page = BeyondSettingsControlsLayout.compute(640, 360);
		expectBox("key binds", page.keyBinds(), 251, 93, 280, 20);
		expectBox("controls mouse", page.mouseSensitivity().control(), 383, 121, 148, 12);
		expectBox("sprint value", page.sprintWindow().value(), 325, 205, 50, 12);
		expectBox("right mode", page.attackMode().control(), 508, 226, 23, 12);
		expect("controls mouse default percent",
			BeyondSettingsControlsLayout.mouseSensitivityText(0.5D).equals("100%"));
		expect("controls mouse min percent",
			BeyondSettingsControlsLayout.mouseSensitivityText(0.0D).equals("0%"));
		expect("controls mouse max percent",
			BeyondSettingsControlsLayout.mouseSensitivityText(1.0D).equals("200%"));
		expect("controls scroll integer",
			BeyondSettingsControlsLayout.scrollSensitivityText(1.0D).equals("1"));
		expect("controls scroll one decimal",
			BeyondSettingsControlsLayout.scrollSensitivityText(1.5D).equals("1.5"));
		expect("controls scroll two decimals",
			BeyondSettingsControlsLayout.scrollSensitivityText(1.25D).equals("1.25"));
		expect("controls scroll minimum",
			BeyondSettingsControlsLayout.scrollSensitivityText(0.01D).equals("0.01"));
		expect("controls scroll maximum",
			BeyondSettingsControlsLayout.scrollSensitivityText(10.0D).equals("10"));
		expect("controls sprint window ticks",
			BeyondSettingsControlsLayout.sprintWindowText(7).equals("7 刻"));
		expect("controls hold mode",
			BeyondSettingsControlsLayout.toggleModeText(false).equals("按住"));
		expect("controls toggle mode",
			BeyondSettingsControlsLayout.toggleModeText(true).equals("切换"));
	}

	private static void orbLabels() {
		for (int[] size : new int[][] {{320,240},{427,240},{480,270},{512,384},{640,360},
				{768,432},{854,480},{960,540},{1280,720},{1920,1080},{3840,2160}}) {
			var page = BeyondSettingsOrbLayout.compute(size[0],size[1]);
			for (int i = 0; i < BeyondSettingsOrbLayout.PAGE_SIZE; i++) {
				Box box = page.itemBox(i);
				var row = BeyondSettingsOrbLayout.row(box);
				expect("icon before label", row.iconX() + row.iconW() < row.textX());
				expect("icon fits", row.iconY() >= 0 && row.iconY() + row.iconH() <= box.height());
				expect("right margin", row.textX() + row.textWidth() < box.width());
				float small = row.textScale(86, 9);
				expect("normal label visible", row.scroll(86,small,2200) == 0 && small*10 <= box.height());
				float scale = row.textScale(256, 9);
				float extra = 257 * scale + 1 - row.textWidth();
				expect("long label begins at start", extra > 0 && row.scroll(256,scale,0) == 0);
				expect("scroll reveals end", Math.abs(row.scroll(256,scale,1100 + Math.round(extra * 55f / row.scale())) - extra) < 0.001f);
				expect("font minimum", scale >= 0.8f * row.scale());
			}
		}
	}

	private static void orbPage() {
		var page = BeyondSettingsOrbLayout.compute(640, 360);
		expectBox("translation shortcut", page.translation(), 251, 93, 280, 20);
		expectBox("orb item 0", page.itemBox(0), 243, 115, 146, 16);
		expectBox("orb item 13", page.itemBox(13), 393, 217, 146, 16);
		expectBox("orb prev", page.prevPage(), 251, 235, 16, 16);
		expectBox("orb next", page.nextPage(), 515, 235, 16, 16);
		expectBox("orb address", page.serverIpField(), 251, 269, 130, 16);
		expectBox("orb key", page.apiKeyField(), 401, 269, 130, 16);
		expect("orb page buttons mirror",
			page.prevPage().x() + page.nextPage().x() + page.nextPage().width() == 782);
		expect("orb labels mirror",
			page.serverIpLabel().x() + page.serverIpLabel().width()
				+ page.apiKeyLabel().x() == 782);
		expect("orb fields mirror",
			page.serverIpField().x() + page.serverIpField().width()
				+ page.apiKeyField().x() == 782);
		expect("orb page size", BeyondSettingsOrbLayout.PAGE_SIZE == 14);
		expect("orb page columns", BeyondSettingsOrbLayout.COLUMNS == 2);
		expect("orb page rows", BeyondSettingsOrbLayout.ROWS == 7);
		expect("orb page grid fills page",
			BeyondSettingsOrbLayout.COLUMNS * BeyondSettingsOrbLayout.ROWS
				== BeyondSettingsOrbLayout.PAGE_SIZE);
		expect("orb list above navigation",
			page.itemBox(13).y() + page.itemBox(13).height() < page.prevPage().y());
		expect("orb navigation above server ip",
			page.prevPage().y() + page.prevPage().height() < page.serverIpLabel().y());
		expect("orb server ip label", BeyondSettingsOrbLayout.SERVER_IP_LABEL.equals("主菜单服务器连接地址"));
		expect("orb api key label", BeyondSettingsOrbLayout.API_KEY_LABEL.equals("API Key"));
		expect("orb api key field same height as server field",
			page.apiKeyField().height() == page.serverIpField().height());
		expect("orb api key field same width as server field",
			page.apiKeyField().width() == page.serverIpField().width());
	}

	private static void scaling() {
		for (int[] size : new int[][] {{320,240}, {426,240}, {427,240}, {480,270}, {512,384}, {640,360},
				{768,432}, {800,600}, {854,480}, {960,540}, {1000,400}, {1280,720}, {1920,1080}, {3840,2160}}) {
			int w = size[0], h = size[1];
			Layout base = BeyondSettingsLayout.compute(w, h);
			Box panel = base.rightPanel();
			for (Box box : List.of(base.leftPanel(), panel)) {
				expect("panel inside", box.x() >= 0 && box.y() >= 0 && box.right() <= w && box.bottom() <= h);
				Box outside = box;
				for (int layer = 1; layer <= 2; layer++) {
					Box inside = box.inset(layer * base.border());
					int t = Math.max(1, Math.round(base.scale()));
					expect("uniform horizontal edges", inside.y() - outside.y() == t && outside.bottom() - inside.bottom() == t);
					expect("uniform vertical edges", inside.x() - outside.x() == t && outside.right() - inside.right() == t);
					outside = inside;
				}
			}
			var left = new ArrayList<Box>();
			left.add(base.headerSettings());
			for (var tab : base.tabs()) left.add(tab.box());
			left.add(base.back());
			checkPage("sidebar", base.leftPanel(), left);
			checkFields("chat", panel, base, base.headerPage(), base.changeLanguage());
			var video = BeyondSettingsVideoLayout.compute(w, h);
			checkFields("video", panel, video, base.headerPage(), video.resourcePacks(), video.skinCustomization(),
				video.moreVideoOptions(), video.qualityLabel(), video.fast(), video.fancy(), video.fabulous());
			var controls = BeyondSettingsControlsLayout.compute(w, h);
			checkFields("controls", panel, controls, base.headerPage(), controls.keyBinds());
			var sound = BeyondSettingsAudioLayout.compute(w, h);
			checkFields("audio", panel, sound, base.headerPage(), sound.moreSoundOptions());
			checkFields("accessibility", panel, BeyondSettingsAccessibilityLayout.compute(w, h), base.headerPage());
			var orb = BeyondSettingsOrbLayout.compute(w, h);
			expect("translation spans both columns", orb.translation().x() == orb.serverIpField().x()
				&& orb.translation().right() == orb.apiKeyField().right());
			expect("translation between header and switches", base.headerPage().bottom() <= orb.translation().y()
				&& orb.translation().bottom() <= orb.itemBox(0).y());
			var boxes = new ArrayList<>(List.of(base.headerPage(), orb.translation(), orb.prevPage(), orb.nextPage(),
				orb.pageIndicator(), orb.serverIpLabel(), orb.serverIpField(), orb.apiKeyLabel(), orb.apiKeyField()));
			for (int i = 0; i < BeyondSettingsOrbLayout.PAGE_SIZE; i++) boxes.add(orb.itemBox(i));
			checkPage("OR+", panel, boxes);
			expect("API label aligned", orb.apiKeyField().x() == orb.apiKeyLabel().x());
			expect("address label aligned", orb.serverIpField().x() == orb.serverIpLabel().x());
			englishTypography(w, h, base.scale());
			expect("aligned sliders", video.maxFramerate().control().x() == controls.mouseSensitivity().control().x());
			expect("aligned modes", controls.sneakMode().value().right() == controls.sprintMode().value().right());
			expect("aligned controls", controls.discreteScrolling().control().x() == controls.sneakMode().control().x());
		}
	}

	private static void englishTypography(int w, int h, float scale) {
		var chat = BeyondSettingsLayout.compute(w, h, true);
		var video = BeyondSettingsVideoLayout.compute(w, h, true);
		var sound = BeyondSettingsAudioLayout.compute(w, h, true);
		var controls = BeyondSettingsControlsLayout.compute(w, h, true);
		var access = BeyondSettingsAccessibilityLayout.compute(w, h, true);
		Box panel = chat.rightPanel();
		checkFields("English chat", panel, chat, chat.headerPage(), chat.changeLanguage());
		checkFields("English audio", panel, sound, chat.headerPage(), sound.moreSoundOptions());
		checkFields("English controls", panel, controls, chat.headerPage(), controls.keyBinds());
		checkFields("English accessibility", panel, access, chat.headerPage());
		var shader = BeyondSettingsVideoLayout.shortcut(w, h, true, true);
		var effects = BeyondSettingsVideoLayout.shortcut(w, h, false, true);
		sameColumn(shader, video.skinCustomization());
		sameColumn(effects, video.moreVideoOptions());
		sameColumn(video.resourcePacks(), video.fast());
		sameColumn(video.skinCustomization(), video.fancy());
		sameColumn(video.moreVideoOptions(), video.fabulous());
		expect("same card gap", Math.abs((effects.x() - shader.right()) - (video.resourcePacks().y() - shader.bottom())) <= 1);
		for (int i = 0; i < VideoEffect.values().length; i++) {
			var row = BeyondSettingsVideoLayout.effectRow(w, h, i, true, true);
			var noSwitch = BeyondSettingsVideoLayout.effectRow(w, h, i, false, true);
			expect("switch does not resize card", row.card().equals(noSwitch.card()) && noSwitch.toggle() == null);
			sameColumn(row.card(), BeyondSettingsVideoLayout.effectRow(w, h, i % 2, true, true).card());
			expect("aligned switch center", Math.abs(row.card().centerY() - row.toggle().centerY()) <= 1);
		}
		checkFields("English video", panel, video, video.resourcePacks(), video.skinCustomization(),
			video.moreVideoOptions(), video.qualityLabel(), video.fast(), video.fancy(), video.fabulous(),
			shader, effects);
		var left = new ArrayList<>(List.of(chat.headerSettings(), chat.back()));
		for (TabBox tab : chat.tabs()) left.add(tab.box());
		checkPage("English sidebar", chat.leftPanel(), left);
		expect("English menu centered", Math.abs(w - panel.right() - chat.leftPanel().x()) <= 1);
		var orb = BeyondSettingsOrbLayout.compute(w, h, true);
		var cells = new ArrayList<>(List.of(chat.headerPage(), orb.translation(), orb.prevPage(), orb.nextPage(),
			orb.pageIndicator(), orb.serverIpLabel(), orb.serverIpField(), orb.apiKeyLabel(), orb.apiKeyField()));
		for (int i = 0; i < BeyondSettingsOrbLayout.PAGE_SIZE; i++) cells.add(orb.itemBox(i));
		checkPage("English OR+", panel, cells);
		// 26.3 ASCII widths including shadow. Even a resource pack with wider glyphs keeps the same size.
		expect("Simulation Distance", video.simulationDistance().label().width() >= 94 * scale);
		expect("Quake Pro", video.fov().value().width() >= 52 * scale);
		expect("Directional Audio", sound.directionalAudio().label().width() >= 84 * scale);
		expect("Toggle", controls.sneakMode().value().width() >= 34 * scale);
		expect("Use Item/Place Block", controls.useMode().label().width() >= 106 * scale);
		expect("Command Suggestions", chat.commandList().label().width() >= 107 * scale);
		expect("Text Background Opacity", chat.bgOpacity().label().width() >= 126 * scale);
		expect("6.0 second(s)", chat.chatDelay().value().width() >= 69 * scale);
		expect("Improved Transparency", video.improvedTransparency().label().width() >= 123 * scale);
		expect("See-Through Leaves", video.seeThroughLeaves().label().width() >= 107 * scale);
		expect("Jukebox/Note Blocks", sound.noteBlocks().label().width() >= 106 * scale);
		for (Field field : List.of(chat.chatDelay(), video.simulationDistance(), sound.ui(),
				controls.useMode(), access.glintStrength())) {
			expect("same English page scale", field.scale() == scale);
			for (int pixels : new int[] {10, 52, 94, 160}) {
				expect("same English label scale", field.label().textScale(true, scale, pixels, 9) == scale);
				expect("same English readout scale", field.value().textScale(true, scale, pixels, 9) == scale);
			}
			expect("Chinese still fits", field.label().textScale(false, scale, 160, 9) < scale);
		}
	}

	// 自动将各页的每一个 Field 纳入检查，包括以后增加的控件。
	private static void checkFields(String name, Box panel, Record layout, Box... stationary) {
		var boxes = new ArrayList<>(List.of(stationary));
		for (var part : layout.getClass().getRecordComponents()) {
			if (part.getType() != Field.class) continue;
			Field row;
			try {
				row = (Field) part.getAccessor().invoke(layout);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(part.getName(), e);
			}
			Box label = row.label(), control = row.control(), value = row.value();
			expect("label alignment", label.y() == control.y() && label.height() == control.height());
			expect("label clearance", label.right() < control.x());
			boxes.add(label);
			boxes.add(control);
			if (value != null) {
				expect("readout aligned", value.y() == control.y() && value.height() == control.height());
				expect("readout clearance", value.x() > label.right()
					&& control.x() - value.right() >= Math.floor(row.scale() * 6));
				boxes.add(value);
			}
		}
		checkPage(name, panel, boxes);
	}

	private static void checkPage(String name, Box area, List<Box> boxes) {
		for (int i = 0; i < boxes.size(); i++) {
			Box a = boxes.get(i);
			expect(name + " inside", a.x() >= area.x() && a.y() >= area.y()
				&& a.right() <= area.right() && a.bottom() <= area.bottom());
			expect(name + " not empty", a.width() > 0 && a.height() > 0);
			for (int j = 0; j < i; j++) {
				Box b = boxes.get(j);
				expect(name + " overlap " + i + "/" + j, a.x() >= b.right() || a.right() <= b.x()
					|| a.y() >= b.bottom() || a.bottom() <= b.y());
			}
		}
	}

	private static void resources() {
		String root = "/assets/orqol/textures/gui/realms/options/";
		for (Tab tab : Tab.values()) {
			for (String key : List.of(tab.icon(), tab.activeIcon())) {
				try (InputStream in = BeyondSettingsSelfTest.class.getResourceAsStream(root + "en/" + key + ".png")) {
					BufferedImage button = ImageIO.read(in);
					expect("English sidebar " + key, button.getWidth() == 111 + BeyondSettingsLayout.EN_EXTRA
						&& button.getHeight() == 17);
				} catch (IOException e) {
					throw new AssertionError("Cannot read English sidebar " + key, e);
				}
			}
		}
		for (String name : new String[] {
			"option_background.png",
			"option_back.png", "option_back_active.png",
			"checkmark.png", "checkmark_active.png", "checkmark_hover.png",
			"orb_switch_on.png", "orb_switch_off.png",
			"orb_page_prev.png", "orb_page_next.png",
			"orb_page_prev_dim.png", "orb_page_next_dim.png",
			"options_video.png", "options_video_active.png",
			"options_music.png", "options_music_active.png",
			"options_controls.png", "options_controls_active.png",
			"options_chatsettings.png", "options_chatsettings_active.png",
			"options_asettings.png", "options_asettings_active.png",
			"options_plus.png", "options_plus_active.png",
			"options_modmenu.png", "options_modmenu_active.png"
		}) {
			String path = root + name;
			try (InputStream in = BeyondSettingsSelfTest.class.getResourceAsStream(path)) {
				expect("resource " + path, in != null);
				if (in != null) {
					expect("resource readable " + path, in.read() >= 0);
				}
			} catch (Exception e) {
				expect("resource readable " + path, false);
			}
		}
	}

	private static void checkHomeGrid(boolean english) {
		var home = BeyondSettingsLayout.home(english);
		var cards = home.cards();
		String prefix = english ? "en/home/" : "home/";
		String path = "/assets/orqol/textures/gui/realms/" + (english ? "home_en.png" : "home.png");
		try (InputStream in = BeyondSettingsSelfTest.class.getResourceAsStream(path)) {
			BufferedImage panel = ImageIO.read(in);
			expect("panel fits art", panel.getWidth() == home.panel().width() && panel.getHeight() == home.panel().height());
		} catch (IOException e) {
			throw new AssertionError("Cannot read " + path, e);
		}
		expect("centered home", home.panel().centerX() == 640 && home.panel().centerY() == 360);
		expect("footer spans grid", cards.get(0).x() == home.done().x() && cards.get(5).right() == home.done().right());
		var boxes = new ArrayList<>(List.of(home.back(), home.help(), home.done()));
		for (int i = 0; i < cards.size(); i++) {
			Box box = cards.get(i);
			boxes.add(box);
			card(prefix + BeyondSettingsLayout.HOME_TABS.get(i).homeSprite(), box.width(), box.height());
			sameColumn(cards.get(i % 3), box);
			expect("same row baseline", box.y() == cards.get(i / 3 * 3).y());
			expect("same width", box.width() == cards.get(0).width());
			if (i % 3 != 0) expect("column gap", box.x() - cards.get(i - 1).right() == 12);
			if (i >= 3) expect("row gap", box.y() - cards.get(i - 3).bottom() == (english ? 12 : 10));
		}
		checkPage(prefix, home.panel(), boxes);
		if (english) card(prefix + "done", home.done().width(), home.done().height());
	}

	private static void sameColumn(Box first, Box second) {
		expect("shared column edges", first.x() == second.x() && first.right() == second.right());
	}

	private static void cards() {
		var home = BeyondSettingsLayout.HOME_TABS;
		expect("home order", home.equals(List.of(Tab.VIDEO, Tab.MUSIC, Tab.CONTROLS,
			Tab.CHAT, Tab.ORB, Tab.MODS)));
		expect("home sprites", home.stream().map(Tab::homeSprite).toList()
			.equals(List.of("video", "music", "controls", "chat", "plus", "mods")));
		try (InputStream in = BeyondSettingsSelfTest.class.getResourceAsStream(
				"/assets/orqol/textures/gui/realms/home.png")) {
			BufferedImage panel = ImageIO.read(in);
			expect("compact settings panel", panel.getWidth() == 502 && panel.getHeight() == 292);
			BufferedImage done = sprite("home/done");
			// 中文完成按钮悬停时整块提亮，保留原本的黑色外框。
			BufferedImage hover = sprite("home/done_hover");
			expect("Chinese footer hover bounds", hover.getWidth() == done.getWidth()
				&& hover.getHeight() == done.getHeight());
			expect("Chinese footer hover frame", hover.getRGB(0, 0) == 0xFF000000);
			expect("Chinese footer hover fill", hover.getRGB(10, 10) != done.getRGB(10, 10));
			expect("done fits compact footer", done.getWidth() == panel.getWidth() - 28
				&& 238 + done.getHeight() + 16 == panel.getHeight());
		} catch (IOException e) {
			throw new AssertionError("Cannot read settings panel", e);
		}

		// 1280 × 720 下每个二级按钮刚好对应一张原尺寸 PNG。
		var video = BeyondSettingsVideoLayout.compute(1280, 720);
		var en = BeyondSettingsVideoLayout.compute(1280, 720, true);
		detail("packs", video.resourcePacks(), en.resourcePacks());
		detail("skin", video.skinCustomization(), en.skinCustomization());
		detail("video_more", video.moreVideoOptions(), en.moreVideoOptions());
		detail("fast", video.fast(), en.fast());
		detail("fancy", video.fancy(), en.fancy());
		detail("fabulous", video.fabulous(), en.fabulous());
		detail("audio_more", BeyondSettingsAudioLayout.compute(1280, 720).moreSoundOptions(),
			BeyondSettingsAudioLayout.compute(1280, 720, true).moreSoundOptions());
		detail("bindings", BeyondSettingsControlsLayout.compute(1280, 720).keyBinds(),
			BeyondSettingsControlsLayout.compute(1280, 720, true).keyBinds());
		detail("language", BeyondSettingsLayout.compute(1280, 720).changeLanguage(),
			BeyondSettingsLayout.compute(1280, 720, true).changeLanguage());
		detail("translation", BeyondSettingsOrbLayout.compute(1280, 720).translation(),
			BeyondSettingsOrbLayout.compute(1280, 720, true).translation());
		for (int width : new int[] {320, 427, 640, 854, 960, 1280, 1920, 3840}) {
			var layout = BeyondSettingsVideoLayout.compute(width, width * 9 / 16);
			expect("presets do not overlap " + width,
				layout.fast().x() + layout.fast().width() <= layout.fancy().x()
				&& layout.fancy().x() + layout.fancy().width() <= layout.fabulous().x());
		}
	}

	private static void detail(String sprite, Box bounds, Box english) {
		card("details/" + sprite, bounds.width(), bounds.height());
		card("en/details/" + sprite, english.width(), english.height());
	}

	private static BufferedImage sprite(String name) throws IOException {
		String path = "/assets/orqol/textures/gui/sprites/realms/" + name + ".png";
		try (InputStream in = BeyondSettingsSelfTest.class.getResourceAsStream(path)) {
			if (in == null) throw new IOException("Missing sprite " + path);
			return ImageIO.read(in);
		}
	}

	private static void card(String name, int width, int height) {
		try {
			BufferedImage normal = sprite(name);
			BufferedImage hover = sprite(name + "_hover");
			boolean fits = normal.getWidth() == width && normal.getHeight() == height
				&& hover.getWidth() == width && hover.getHeight() == height;
			expect("card size " + name, fits);
			if (!fits) return;
			boolean valid = true;
			for (int y = 0; y < height; y++) {
				for (int x = 0; x < width; x++) {
					boolean edge = x < 2 || y < 2 || x >= width - 2 || y >= height - 2;
					int color = normal.getRGB(x, y);
					valid &= (color >>> 24) == 255 && (!edge || color == 0xFF000000)
						&& hover.getRGB(x, y) == (edge ? 0xFFFFFFFF : color);
				}
			}
			expect("only border changes on hover " + name, valid);
		} catch (IOException e) {
			throw new AssertionError("Cannot read " + name, e);
		}
	}

	private static void expectBox(String name, Box box, int x, int y, int width, int height) {
		expect(name + " x", box.x() == x);
		expect(name + " y", box.y() == y);
		expect(name + " width", box.width() == width);
		expect(name + " height", box.height() == height);
	}

	private static void expect(String name, boolean condition) {
		checks++;
		if (!condition) {
			failures++;
			System.out.println("FAIL: " + name);
		}
	}

	private static void end() {
		if (failures > 0) {
			System.out.println("FAILED: " + failures + " of " + checks + " Beyond settings check(s)");
			System.exit(1);
		}
		System.out.println("all " + checks + " Beyond settings checks passed");
	}
}
