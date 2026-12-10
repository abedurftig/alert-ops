package dev.alertops.matcher;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * A single label matcher, e.g. {@code namespace=~"prod-.*"}. Semantics follow
 * Alertmanager: a missing label is treated as the empty string and regular expressions
 * are fully anchored.
 */
public record Matcher(String label, MatchOp op, String value) {

	public Matcher {
		value = (value != null) ? value : "";
	}

	public Compiled compile() {
		Pattern pattern = this.op.isRegex() ? Pattern.compile("^(?:" + this.value + ")$") : null;
		return new Compiled(this, pattern);
	}

	@Override
	public String toString() {
		return this.label + this.op.symbol() + "\"" + this.value + "\"";
	}

	public record Compiled(Matcher matcher, Pattern pattern) {

		public boolean test(Map<String, String> labels) {
			String actual = labels.getOrDefault(this.matcher.label(), "");
			if (actual == null) {
				actual = "";
			}
			return switch (this.matcher.op()) {
				case EQUAL -> actual.equals(this.matcher.value());
				case NOT_EQUAL -> !actual.equals(this.matcher.value());
				case REGEX -> this.pattern.matcher(actual).matches();
				case NOT_REGEX -> !this.pattern.matcher(actual).matches();
			};
		}

	}

}
