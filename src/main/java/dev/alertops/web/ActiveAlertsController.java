package dev.alertops.web;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import dev.alertops.alert.AccessScope;
import dev.alertops.alert.AlertRepository;
import dev.alertops.alert.AlertState;
import dev.alertops.alert.FilterOptions;
import dev.alertops.alert.LabelFilter;
import dev.alertops.support.Htmx;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Landing page: alerts that need attention right now.
 */
@Controller
class ActiveAlertsController {

	private static final int LIMIT = 500;

	private final AlertRepository alerts;

	private final FilterOptions filterOptions;

	private final Clock clock;

	ActiveAlertsController(AlertRepository alerts, FilterOptions filterOptions, Clock clock) {
		this.alerts = alerts;
		this.filterOptions = filterOptions;
		this.clock = clock;
	}

	@GetMapping("/")
	String index(@RequestParam(required = false) String cluster, @RequestParam(required = false) String namespace,
			@RequestParam(required = false) String filter, AccessScope scope, HttpServletRequest request,
			Model model) {
		LabelFilter labelFilter = LabelFilter.of(cluster, namespace, filter).within(scope);
		boolean htmx = Htmx.isHtmx(request);
		if (htmx) {
			model.addAttribute("filter", labelFilter);
		}
		else {
			this.filterOptions.addTo(model, labelFilter);
		}
		Map<AlertState, Long> counts = this.alerts
			.countByState(List.of(AlertState.FIRING, AlertState.AWAITING_MANUAL_RESOLVE), labelFilter);
		model.addAttribute("firingCount", counts.get(AlertState.FIRING));
		model.addAttribute("awaitingCount", counts.get(AlertState.AWAITING_MANUAL_RESOLVE));
		model.addAttribute("fires24h",
				this.alerts.countStartedSince(this.clock.instant().minus(Duration.ofHours(24)), labelFilter));
		model.addAttribute("awaiting", this.alerts.findByState(AlertState.AWAITING_MANUAL_RESOLVE, labelFilter, LIMIT));
		model.addAttribute("firing", this.alerts.findByState(AlertState.FIRING, labelFilter, LIMIT));
		model.addAttribute("htmx", htmx);
		return htmx ? "index :: active" : "index";
	}

}
