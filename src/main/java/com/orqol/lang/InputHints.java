package com.orqol.lang;

import com.linguafranca.core.Normalizer;

import java.util.regex.Pattern;

/** Recognize a finished input hint before colour runs or ASCII words lose their context. */
public final class InputHints {
	private InputHints() {}

	private static final String MODIFIER = "(?:(?:Left|Right)\\h+)?(?:Shift|Ctrl|Alt|Control|Super)";
	private static final String KEY = "(?:" + MODIFIER + "|Esc(?:ape)?|Tab|Page\\h*(?:Up|Down)|Home|End|Insert|Delete"
		+ "|Enter|Space|Backspace|Caps Lock|Num Lock|Scroll Lock|Pause|Print Screen|Up|Down|Left|Right|F\\d{1,2}|[A-Z0-9])";
	private static final Pattern SHORTCUT = Pattern.compile(
		"(?i)(?:Shift|Ctrl|Alt|Esc|(?:Left|Right)\\h+(?:Shift|Ctrl|Alt|Control|Super)|F\\d{1,2}|"
		+ "(?:(?:" + MODIFIER + "|F\\d{1,2})\\h*\\+\\h*)++(?:" + KEY + ")?)[：:]?");
	// Home, End, Tab etc. have ordinary translations outside a key binding.
	private static final Pattern LOCAL_KEY = Pattern.compile(
		"(?i)(?:(?:按[住下]?|键[：:]?|左|右)\\h*[《（(\\[［【]?\\h*" + KEY
		+ "|[《\\[［【]" + KEY + "[》\\]］】]"
		+ "|(?<![a-z0-9_])(?:Shift|Ctrl|Esc|F\\d{1,2}|Alt(?=\\h*\\+))(?!-)"
		+ "|(?<![a-z0-9_])" + KEY + "(?=\\h*[》）)\\]］】]?键))(?![a-z0-9_])");

	private static final String HEAD = "/(?:\\?|[a-zA-Z][a-zA-Z0-9_:-]*)";
	private static final Pattern COMMAND = Pattern.compile("(?<![a-zA-Z0-9_:/])" + HEAD);
	// A source line can also start with a command, e.g. "/friend to add them as a friend".
	private static final Pattern SYNTAX = Pattern.compile(
		"(?i)[(（]?" + HEAD + "(?:\\h++(?!(?:to|and|or|for|with|is|the|a)\\b)[a-z0-9_<>.\\[\\]:|+?-]++)*+[)）]?");
	private static final Pattern HELP = Pattern.compile(
		"[a-z][a-z0-9_-]*(?:\\h++[a-z0-9_<>.\\[\\]:|+\\p{IsHan}-]++)*+");
	private static final Pattern MACRO = Pattern.compile("[a-z0-9_]+ \\[[^\\]]+] -> /.+");

	public static boolean keep(String label) {
		if (label == null || label.length() < 2) return false;
		int slash = label.indexOf('/');
		if ((slash == 0 || slash == 1) && SYNTAX.matcher(label).matches()) return true;
		if (slash >= 0 && label.contains("] -> /") && MACRO.matcher(label).matches()) return true;
		if (label.charAt(0) < 128 && (label.length() <= 16 || label.indexOf('+') >= 0)
				&& SHORTCUT.matcher(label).matches()) return true;
		int firstHan = 0;
		while (firstHan < label.length() && !Normalizer.isCjk(label.charAt(firstHan))) firstHan++;
		if (firstHan == label.length() || !Normalizer.hasLatinLetter(label)) return false;
		if (slash >= 0) {
			if (label.startsWith("[ORQoL]")) return true;
			var cmd = COMMAND.matcher(label);
			if (cmd.find() && (cmd.start() <= 1 || firstHan < cmd.start())) return true;
		}
		// Local help prints the subcommand and its Chinese explanation on one line.
		int separator = label.indexOf(" — ");
		if (separator < 0) separator = label.indexOf(" - "); // LF normalizes dashes.
		if (separator > 0 && HELP.matcher(label).region(0, separator).matches()) return true;
		return LOCAL_KEY.matcher(label).find();
	}
}
