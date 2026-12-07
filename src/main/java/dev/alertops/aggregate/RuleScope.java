package dev.alertops.aggregate;

/**
 * Which occurrences an aggregation looks at: all of them, those handled by the built-in
 * default rule, or those assigned to one specific rule.
 */
public record RuleScope(Kind kind, Long ruleId) {

	public static final RuleScope ALL = new RuleScope(Kind.ALL, null);

	public static final RuleScope DEFAULT = new RuleScope(Kind.DEFAULT, null);

	public enum Kind {

		ALL, DEFAULT, RULE

	}

	public static RuleScope rule(long id) {
		return new RuleScope(Kind.RULE, id);
	}

	public static RuleScope parse(String value) {
		if (value == null || value.isBlank() || value.equals("all")) {
			return ALL;
		}
		if (value.equals("default")) {
			return DEFAULT;
		}
		try {
			return rule(Long.parseLong(value));
		}
		catch (NumberFormatException ex) {
			return ALL;
		}
	}

	public String key() {
		return switch (this.kind) {
			case ALL -> "all";
			case DEFAULT -> "default";
			case RULE -> String.valueOf(this.ruleId);
		};
	}

	/** SQL condition on {@code alert_occurrence o}; binds {@code :ruleId}. */
	String sqlCondition() {
		return switch (this.kind) {
			case ALL -> "";
			case DEFAULT -> " and o.rule_id is null";
			case RULE -> " and o.rule_id = :ruleId";
		};
	}

}
