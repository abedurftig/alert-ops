package dev.alertops.web;

import dev.alertops.alert.AccessScope;
import dev.alertops.alert.AlertOccurrence;
import dev.alertops.alert.AlertRepository;
import dev.alertops.alert.ManualResolveService;
import dev.alertops.notify.NotificationService;
import dev.alertops.silence.SilenceService;
import dev.alertops.support.Htmx;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class AlertController {

	private final AlertRepository alerts;

	private final ManualResolveService resolveService;

	private final SilenceService silences;

	private final NotificationService notifications;

	AlertController(AlertRepository alerts, ManualResolveService resolveService, SilenceService silences,
			NotificationService notifications) {
		this.alerts = alerts;
		this.resolveService = resolveService;
		this.silences = silences;
		this.notifications = notifications;
	}

	@GetMapping("/alerts/{id}")
	String detail(@PathVariable long id, AccessScope scope, Model model) {
		AlertOccurrence occurrence = findVisible(id, scope);
		model.addAttribute("alert", occurrence);
		model.addAttribute("events", this.alerts.findEvents(id));
		model.addAttribute("history", this.alerts.findByFingerprint(occurrence.fingerprint(), 50));
		model.addAttribute("silences",
				occurrence.state().isOpen() ? this.silences.matchingAlert(occurrence.labels()) : java.util.List.of());
		model.addAttribute("deliveries", this.notifications.deliveriesFor(id));
		return "alert";
	}

	/**
	 * From the active page (HTMX) the resolved row is removed; from the detail page the
	 * browser is redirected back to the detail view.
	 */
	@PostMapping("/alerts/{id}/resolve")
	String resolve(@PathVariable long id, @RequestParam(required = false) String comment,
			AccessScope scope, Authentication authentication, HttpServletRequest request,
			HttpServletResponse response, RedirectAttributes redirect) {
		findVisible(id, scope);
		boolean resolved = this.resolveService.resolve(id, authentication.getName(), comment);
		if (Htmx.isHtmx(request)) {
			// htmx 4 fires HX-Trigger events on the source element after the swap; the form is gone
			// by then, so target body explicitly for the active list's "from:body" listener.
			response.setHeader("HX-Trigger", "{\"alert-resolved\": {\"target\": \"body\"}}");
			return "fragments :: empty";
		}
		redirect.addFlashAttribute("flash", resolved ? "Alert resolved." : "Alert was already closed.");
		return "redirect:/alerts/" + id;
	}

	/** Alerts outside the user's access scope are answered like missing ones. */
	private AlertOccurrence findVisible(long id, AccessScope scope) {
		return this.alerts.findById(id)
			.filter(o -> scope.allows(o.labels()))
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
	}

}
