package com.orqol.lang;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Server display names, distinct from translated rarity words, tools and realm permissions. */
public final class OriginalLabels {
	private OriginalLabels() {}

	private static final Set<String> TIERS = Set.of("VIP", "PRO", "MVP", "ELITE", "ULTRA", "MYTHIC",
		"MEDIA", "ADMIN", "MOD", "SR.MOD", "SR. MOD", "SRMOD", "CREATOR", "HELPER", "MODERATOR");
	private static final Set<String> ROLES = Set.of("OWNER", "PLAYER", "GUIDE", "TEAM", "STAFF", "BUILDER", "SUPPORTER");
	private static final Pattern DECORATED = Pattern.compile(
		"(?i)(?:(?:(?:your |current )?rank[: ]++)?(?:[•\\[【]\\s*+)?"
		+ "(?:VIP|PRO|MVP|ELITE|ULTRA|MYTHIC|MEDIA|CREATOR|ADMIN|SR\\.?\\s*MOD|MOD|GUIDE|TEAM|STAFF|OWNER|PLAYER|HELPER|MODERATOR|BUILDER|SUPPORTER)"
		+ "\\+?(?:[\\]】])?(?: rank)?\\s*+)++");

	public static boolean keep(String raw) {
		if (raw == null || raw.length() < 2 || raw.length() > 160) return false;
		String s = raw.strip();
		if (s.equalsIgnoreCase("Marauder") || s.equalsIgnoreCase("The Marauder")) return true;
		if (s.equalsIgnoreCase("Rank") || s.equalsIgnoreCase("Ranks") || s.equalsIgnoreCase("Your Rank")
				|| s.equalsIgnoreCase("Your Rank:") || s.equalsIgnoreCase("Current Rank")
				|| s.equalsIgnoreCase("Current Rank:") || s.equalsIgnoreCase("Rank:")) return true;
		if (s.length() <= 12) {
			String upper = s.toUpperCase(Locale.ROOT);
			if (TIERS.contains(upper) || ROLES.contains(s)) return true;
		}
		return !s.isEmpty() && (s.charAt(0) == '•' || s.charAt(0) == '[' || s.charAt(0) == '【'
				|| s.endsWith("+") || s.regionMatches(true, s.length() - 5, " rank", 0, 5)
				|| s.regionMatches(true, 0, "Rank", 0, 4) || s.regionMatches(true, 0, "Your Rank", 0, 9)
				|| s.regionMatches(true, 0, "Current Rank", 0, 12))
			&& DECORATED.matcher(s).matches();
	}
}

