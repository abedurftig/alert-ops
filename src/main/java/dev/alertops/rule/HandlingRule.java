package dev.alertops.rule;

import dev.alertops.matcher.Matcher;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

public record HandlingRule(Long id, String name, String description, int priority, boolean enabled,
		List<Matcher> matchers, List<String> groupBy, boolean sticky, Instant createdAt, Instant updatedAt,
		String updatedBy) {

	public String matchersText() {
		if (this.matchers.isEmpty()) {
			return "{} (matches everything)";
		}
		return this.matchers.stream().map(Matcher::toString).collect(Collectors.joining(", ", "{", "}"));
	}

	public String groupByText() {
		return String.join(", ", this.groupBy);
	}

}
