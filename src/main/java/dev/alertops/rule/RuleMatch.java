package dev.alertops.rule;

import java.util.List;

import dev.alertops.support.Labels;

/**
 * The outcome of evaluating the handling rules for one alert.
 *
 * @param ruleId the matching rule, or {@code null} for the built-in default
 */
public record RuleMatch(Long ruleId, String ruleName, List<String> groupBy, boolean sticky) {

	public static final RuleMatch DEFAULT = new RuleMatch(null, "Default", List.of(Labels.ALERTNAME), false);

	public boolean isDefault() {
		return this.ruleId == null;
	}

}
