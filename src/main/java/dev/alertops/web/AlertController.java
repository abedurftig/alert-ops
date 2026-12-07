package dev.alertops.web;

import dev.alertops.alert.AlertOccurrence;
import dev.alertops.alert.AlertRepository;
import dev.alertops.alert.ManualResolveService;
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

	AlertController(AlertRepository alerts, ManualResolveService resolveService) {
		this.alerts = alerts;
		this.resolveService = resolveService;
	}

	@GetMapping("/alerts/{id}")
	String detail(@PathVariable long id, Model model) {
		AlertOccurrence occurrence = this.alerts.findById(id)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
		model.addAttribute("alert", occurrence);
		model.addAttribute("events", this.alerts.findEvents(id));
		model.addAttribute("history", this.alerts.findByFingerprint(occurrence.fingerprint(), 50));
		return "alert";
	}

	/**
	 * From the active page (HTMX) the resolved row is removed; from the detail page the
	 * browser is redirected back to the detail view.
	 */
	@PostMapping("/alerts/{id}/resolve")
	String resolve(@PathVariable long id, @RequestParam(required = false) String comment,
			Authentication authentication, HttpServletRequest request, HttpServletResponse response,
			RedirectAttributes redirect) {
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

}
