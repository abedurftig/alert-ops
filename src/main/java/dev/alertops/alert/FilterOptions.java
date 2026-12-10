package dev.alertops.alert;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import dev.alertops.alert.AccessScope;
import dev.alertops.alert.AlertRepository;
import dev.alertops.alert.LabelFilter;

import org.springframework.stereotype.Component;
import org.springframework.ui.Model;

/**
 * Adds the label filter and the values for its cluster/namespace dropdowns to a model,
 * for pages that include the {@code fragments :: labelFilter} form controls.
 */
@Component
public class FilterOptions {

	private static final Duration LOOKBACK = Duration.ofDays(30);

	private static final int MAX_VALUES = 200;

	private final AlertRepository alerts;

	private final Clock clock;

	FilterOptions(AlertRepository alerts, Clock clock) {
		this.alerts = alerts;
		this.clock = clock;
	}

	public void addTo(Model model, LabelFilter filter) {
		model.addAttribute("filter", filter);
		model.addAttribute("clusters", values(LabelFilter.CLUSTER, filter.cluster(), filter.scope()));
		model.addAttribute("namespaces", values(LabelFilter.NAMESPACE, filter.namespace(), filter.scope()));
	}

	/**
	 * Known values of a label among the alerts the user may see, always including the
	 * selected one (e.g. from a bookmarked URL).
	 */
	private List<String> values(String label, String selected, AccessScope scope) {
		List<String> values = new ArrayList<>(
				this.alerts.distinctLabelValues(label, this.clock.instant().minus(LOOKBACK), scope, MAX_VALUES));
		if (selected != null && !values.contains(selected)) {
			values.add(0, selected);
		}
		return values;
	}

}
