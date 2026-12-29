package com.orqol.lang;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 动态地名句式：{@code PolarN1ght's Realm → PolarN1ght 的领域}。
 *
 * <p>为什么需要：Origin Realms 的 Boss 条/领域名是「玩家名 + 所有格 + 地点」动态拼的，
 * 词典里永远不会有这样的整串。只能按句式处理——**玩家名原样保留**，只翻后缀。
 *
 * <p>这是从 {@code BossBarOverlay} 里抽出来的纯逻辑，便于 {@code overlayTest} 离线断言。
 * 大小写：地点只认首字母大写（服务端就是这么下发的）；名字保留原样（含大小写）。
 */
public final class PlaceNames {
	/** 名字 3–16 位（与玩家名限制一致），后接所有格（直/弯引号）和地点。 */
	private static final Pattern POSSESSIVE = Pattern.compile(
		"^([A-Za-z0-9_]{3,16})['\u2019]s\\s+(Realm|Island|Home|Plot|Shop|World)$");
	/**
	 * 名字本身以 s 结尾时服务端只加撇号：{@code Jacks' Realm → Jacks 的领域}
	 * （与 lingua-franca 的 {@code POSSESSIVE_S_PLACE} 一致）。
	 */
	private static final Pattern POSSESSIVE_S = Pattern.compile(
		"^([A-Za-z0-9_]{2,15}s)['\u2019]\\s+(Realm|Island|Home|Plot|Shop|World)$",
		Pattern.CASE_INSENSITIVE);

	private PlaceNames() {
	}

	/** The enhanced channel sends local landmarks instead of the island name in town. */
	public static boolean isOriginIsles(String value) {
		return switch (value) {
			case "Origin Isles", "Founders Fountain", "Air Balloon Platform", "Marketplace",
				"Peanut's Pets", "Cosmo's Cosmetics", "Fabrick Furniture", "The Broken Record",
				"Badger's Cabin", "Badger's Camp", "Ruby Exchange", "The Cemetery", "Greenhouse",
				"Bundle Bazaar", "The Mines", "Museum of Artifacts", "Fracture Forge", "Auction House" -> true;
			case null, default -> false;
		};
	}

	public static boolean isPlayerRealm(String value) {
		return value != null && value.endsWith(" Realm")
			&& (POSSESSIVE.matcher(value).matches() || POSSESSIVE_S.matcher(value).matches());
	}

	/**
	 * @return 中文句式；不是「名字 + 's + 地点」就返回 null（调用方继续查词典）
	 */
	public static String possessive(String text) {
		if (text == null || text.length() < 4) {
			return null;
		}
		Matcher matcher = POSSESSIVE.matcher(text);
		if (!matcher.matches()) {
			matcher = POSSESSIVE_S.matcher(text);
			if (!matcher.matches()) {
				return null;
			}
		}
		String place = switch (matcher.group(2)) {
			case "Realm" -> "领域";
			case "Island" -> "岛屿";
			case "Home" -> "家园";
			case "Plot" -> "地皮";
			case "Shop" -> "商店";
			case "World" -> "世界";
			default -> null;
		};
		return place == null ? null : matcher.group(1) + " 的" + place;
	}
}
