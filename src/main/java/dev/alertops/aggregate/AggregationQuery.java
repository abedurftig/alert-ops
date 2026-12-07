package dev.alertops.aggregate;

import java.util.List;

import dev.alertops.alert.LabelFilter;
import dev.alertops.support.Labels;

/**
 * @param groupBy validated label names to group occurrences by
 * @param filter label filter restricting which occurrences are counted
 */
public record AggregationQuery(RuleScope scope, TimeWindow window, List<String> groupBy, LabelFilter filter) {

	public AggregationQuery {
		groupBy = groupBy.stream().filter(Labels::isValidName).distinct().toList();
		if (groupBy.isEmpty()) {
			groupBy = List.of(Labels.ALERTNAME);
		}
		filter = (filter != null) ? filter : LabelFilter.NONE;
	}

	public AggregationQuery(RuleScope scope, TimeWindow window, List<String> groupBy) {
		this(scope, window, groupBy, LabelFilter.NONE);
	}

	public String groupByText() {
		return String.join(", ", this.groupBy);
	}

}
