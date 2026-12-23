package com.orqol.gui;

import java.util.Locale;

/** 金额只存整数字，分隔符只出现在界面上。 */
final class ListingPrice {
	private int amount;
	private String display = "";

	int amount() { return amount; }
	String display() { return display; }

	boolean append(int digit) {
		if (digit < 0 || digit > 9 || amount >= 100_000_000 || (amount == 0 && digit == 0)) return false;
		set(amount * 10 + digit);
		return true;
	}

	void backspace() { set(amount / 10); }
	void clear() { set(0); }

	private void set(int value) {
		amount = value;
		display = value == 0 ? "" : String.format(Locale.ROOT, "%,d", value);
	}
}
