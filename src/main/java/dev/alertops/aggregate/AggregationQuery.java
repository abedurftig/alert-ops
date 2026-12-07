package dev.alertops.aggregate;

import java.util.List;

import dev.alertops.support.Labels;

/**
 * @param groupBy validated label names to group occurrences by
 */
public record AggregationQuery(RuleScope scope, TimeWindow window, List<String> groupBy) {

	public AggregationQuery {
		groupBy = groupBy.stream().filter(Labels::isValidName).distinct().toList();
		if (groupBy.isEmpty()) {
			groupBy = List.of(Labels.ALERTNAME);
		}
	}

	public String groupByText() {
		return String.join(", ", this.groupBy);
	}

}
