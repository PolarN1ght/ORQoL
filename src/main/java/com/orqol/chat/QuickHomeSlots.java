package com.orqol.chat;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static com.orqol.chat.ChatOrbLayout.*;

/** Server evidence for this connection only. A scroll preference is never evidence of ownership. */
public final class QuickHomeSlots {
	public enum Notice { IGNORED, TAKEN, DELETED }
	public static final int PAGE_SIZE = 15;

	private static final Pattern REGIONAL = Pattern.compile("(?i)(?:O[RYGBOPI]|H)(?:10|[1-9])");
	private static final Pattern NOTICE = Pattern.compile(
		"\uF821[\uA45C\uA45F\uA460\uA461]\uF801 (You have created a new home, |You already have a home named |"
			+ "You've deleted your home, )([\\p{L}\\p{N}_-]{1,32})!");
	// One bit per number. Rendering the label never needs to scan or format ten possible names.
	private final Map<String, Integer> used = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private List<String> fullPage = List.of();
	private boolean synced;
	private String manual;

	private static boolean quickName(String name, String fallback) {
		if (REGIONAL.matcher(name).matches()) return true;
		String base = homeBase(fallback);
		if (!name.regionMatches(true, 0, base, 0, base.length())) return false;
		String number = name.substring(base.length());
		return number.equals("10") || (number.length() == 1 && number.charAt(0) >= '1' && number.charAt(0) <= '9');
	}

	private boolean update(String name, String fallback, boolean taken) {
		if (!quickName(name, fallback)) return false;
		boolean ten = name.endsWith("10");
		int number = ten ? 10 : name.charAt(name.length() - 1) - '0';
		String base = name.substring(0, name.length() - (ten ? 2 : 1));
		int bit = 1 << (number - HOME_MIN);
		int before = used.getOrDefault(base, 0);
		int after = taken ? before | bit : before & ~bit;
		if (after == 0) used.remove(base);
		else used.put(base, after);
		synced = true;
		return true;
	}

	/** An incomplete response can add names, but cannot establish that other homes disappeared. */
	public boolean suggestions(Collection<String> names, String fallback) {
		boolean found = false;
		for (String name : names) found |= update(name, fallback, true);
		return found;
	}

	/** Called only for an unfiltered Tab reply with case-insensitive names. */
	public boolean coveredBy(Set<String> names) {
		for (var entry : used.entrySet()) {
			for (int bits = entry.getValue(); bits != 0; bits &= bits - 1) {
				if (!names.contains(homeLabel(entry.getKey(), HOME_MIN + Integer.numberOfTrailingZeros(bits)))) return false;
			}
		}
		return true;
	}

	/** A complete server list supersedes even earlier creation notices, including an empty list. */
	public void snapshot(Collection<String> names, String fallback) {
		used.clear();
		fullPage = List.of();
		synced = true;
		suggestions(names, fallback);
	}

	public void menuEntry(String name, String fallback) {
		update(name, fallback, true);
	}

	/** Only a packed grid ending in explicit free slots can disprove earlier evidence.
	 * Unknown cells, a gap during reordering or a full page may hide more entries. */
	public boolean reconcilePage(List<String> page, String fallback) {
		if (page.size() != PAGE_SIZE) return false;
		int count = 0;
		for (int index = 0; index < page.size(); index++) {
			String name = page.get(index);
			if (name == null) return false;
			if (name.isEmpty()) continue;
			if (index != count) return false;
			count++;
		}
		if (count == PAGE_SIZE) {
			if (fullPage.isEmpty()) fullPage = List.copyOf(page);
			return false;
		}
		// A disjoint last page after a full first page is not the entire list.
		List<String> names = page.subList(0, count);
		if (!fullPage.isEmpty() && count > 0 && Collections.disjoint(fullPage, names)) return false;
		snapshot(names, fallback);
		return true;
	}

	public Notice notice(String raw, String fallback) {
		var match = NOTICE.matcher(raw);
		if (!match.matches()) return Notice.IGNORED;
		String name = match.group(2);
		boolean deleted = match.group(1).startsWith("You've deleted");
		if (!update(name, fallback, !deleted)) return Notice.IGNORED;
		if (name.equalsIgnoreCase(manual)) manual = null;
		return deleted ? Notice.DELETED : Notice.TAKEN;
	}

	/** A deliberate wheel selection must remain reachable for Shift-click, even if occupied. */
	public void select(String label) {
		manual = label;
	}

	public int number(String base, int preferred) {
		preferred = clampHomeNumber(preferred);
		if (!synced || (manual != null && manual.equalsIgnoreCase(homeLabel(base, preferred)))) return preferred;
		int firstFree = HOME_MIN + Integer.numberOfTrailingZeros(~used.getOrDefault(homeBase(base), 0));
		return firstFree <= HOME_MAX ? firstFree : preferred;
	}

	public void clear() {
		used.clear();
		fullPage = List.of();
		synced = false;
		manual = null;
	}
}
