package com.orqol.crafting;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Rules derived from the server's 6-row catalogue. Never match by carrier or by slot alone. */
final class CatalogRules {
	private CatalogRules() {}

	enum Page { OTHER, ITEMS, RECIPES }
	enum Action {
		RECIPE(0), USES(1);
		final int button;
		Action(int button) { this.button = button; }
	}

	record Identity(String id, Float model, Object variant) {
		Identity(String id, Float model) { this(id, model, null); }
		boolean matches(Identity other) {
			if (!id.equals(other.id)) return false;
			// Many unrelated custom stacks share the same vanilla carrier. A Polymer ID
			// distinguishes those stacks; for plain carriers also require identical model data.
			return (id.startsWith("originrealms:") || java.util.Objects.equals(model, other.model))
				&& java.util.Objects.equals(variant, other.variant);
		}
	}

	record Result(int slot, Identity identity, boolean recipes, boolean uses) {
		boolean supports(Action action) { return action == Action.RECIPE ? recipes : uses; }
	}

	static final int ABSENT = -1, AMBIGUOUS = -2, UNSUPPORTED = -3;
	static final int FILTER_SLOT = 53;

	static boolean resultSlot(Page page, int slot) {
		// Top two rows and rightmost column are controls, including Place Recipe.
		return page != Page.OTHER && slot >= 18 && slot < 54 && slot % 9 != 8;
	}

	static int select(List<Result> results, Identity target, Action action) {
		int found = ABSENT;
		for (Result result : results) {
			if (!resultSlot(Page.ITEMS, result.slot()) || !target.matches(result.identity())) continue;
			if (found != ABSENT) return AMBIGUOUS;
			found = result.supports(action) ? result.slot() : UNSUPPORTED;
		}
		return found;
	}

	static boolean hint(String text, Action action) {
		String lower = text.toLowerCase(Locale.ROOT);
		return action == Action.RECIPE
			? lower.contains("show recipes") || lower.contains("显示配方") || lower.contains("查看配方")
			: lower.contains("show uses") || lower.contains("显示用途") || lower.contains("查看用途");
	}

	static boolean matchesTitle(String title, String query) {
		return !query.isEmpty() && title.toLowerCase(Locale.ROOT).contains(
			"search: \"" + query.toLowerCase(Locale.ROOT) + "\"");
	}

	static boolean restricted(String title) {
		return title.indexOf('\ue022') >= 0 || title.indexOf('\ue023') >= 0 || title.indexOf('\ue024') >= 0;
	}

	private static final Pattern GLYPHS = Pattern.compile("§.|[\\ue000-\\uf8ff\\ua000-\\uafff]");
	private static final Pattern NAME = Pattern.compile("[\\p{IsLatin}0-9 &'’.,()!+\\-]{1,80}");

	static String clean(String text) {
		if (text == null || text.length() > 256) return "";
		String label = GLYPHS.matcher(text).replaceAll("").strip().replaceAll(" +", " ");
		return NAME.matcher(label).matches() ? label : "";
	}

	static String itemName(String id) {
		// Cosmetic tokens are listed by the cosmetic's name, without the internal suffix.
		return pretty(id.startsWith("originrealms:") && id.endsWith("_token")
			? id.substring(0, id.length() - 6) : id);
	}

	static String pretty(String id) {
		StringBuilder name = new StringBuilder();
		for (String part : id.substring(id.indexOf(':') + 1).split("_")) {
			if (part.isEmpty()) continue;
			if (!name.isEmpty()) name.append(' ');
			name.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
		}
		return clean(name.toString());
	}
}
