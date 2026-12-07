package dev.alertops.web;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import dev.alertops.alert.AlertRepository;
import dev.alertops.alert.AlertState;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Landing page: alerts that need attention right now.
 */
@Controller
class ActiveAlertsController {

	private static final int LIMIT = 500;

	private final AlertRepository alerts;

	private final Clock clock;

	ActiveAlertsController(AlertRepository alerts, Clock clock) {
		this.alerts = alerts;
		this.clock = clock;
	}

	@GetMapping("/")
	String index(HttpServletRequest request, Model model) {
		Map<AlertState, Long> counts = this.alerts
			.countByState(List.of(AlertState.FIRING, AlertState.AWAITING_MANUAL_RESOLVE));
		model.addAttribute("firingCount", counts.get(AlertState.FIRING));
		model.addAttribute("awaitingCount", counts.get(AlertState.AWAITING_MANUAL_RESOLVE));
		model.addAttribute("fires24h", this.alerts.countStartedSince(this.clock.instant().minus(Duration.ofHours(24))));
		model.addAttribute("awaiting", this.alerts.findByState(AlertState.AWAITING_MANUAL_RESOLVE, LIMIT));
		model.addAttribute("firing", this.alerts.findByState(AlertState.FIRING, LIMIT));
		return Htmx.isHtmx(request) ? "index :: active" : "index";
	}

}
