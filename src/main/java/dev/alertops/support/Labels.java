package dev.alertops.support;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

public final class Labels {

	/** Prometheus label name syntax. Also guards dynamic SQL built from label names. */
	public static final Pattern LABEL_NAME = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

	public static final String ALERTNAME = "alertname";

	private Labels() {
	}

	public static boolean isValidName(String name) {
		return name != null && LABEL_NAME.matcher(name).matches();
	}

	/**
	 * Parses a comma/space separated list of label names, dropping blanks and duplicates.
	 */
	public static List<String> parseList(String value) {
		if (value == null) {
			return List.of();
		}
		List<String> result = new ArrayList<>();
		Arrays.stream(value.split("[,\\s]+")).map(String::trim).filter(s -> !s.isEmpty()).forEach(s -> {
			if (!result.contains(s)) {
				result.add(s);
			}
		});
		return result;
	}

}
