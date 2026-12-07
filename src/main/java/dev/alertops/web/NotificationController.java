package dev.alertops.web;

import java.util.List;

import dev.alertops.ingest.NotificationRepository;
import dev.alertops.ingest.NotificationRepository.NotificationSummary;
import dev.alertops.support.Json;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * Raw audit log of received webhook calls.
 */
@Controller
class NotificationController {

	private static final int PAGE_SIZE = 50;

	private final NotificationRepository notifications;

	private final Json json;

	NotificationController(NotificationRepository notifications, Json json) {
		this.notifications = notifications;
		this.json = json;
	}

	@GetMapping("/notifications")
	String list(@RequestParam(required = false) Long before, HttpServletRequest request, Model model) {
		List<NotificationSummary> page = this.notifications.findPage(before, PAGE_SIZE);
		model.addAttribute("notifications", page);
		model.addAttribute("nextBefore", (page.size() == PAGE_SIZE) ? page.getLast().id() : null);
		return Htmx.isHtmx(request) ? "notifications :: rows" : "notifications";
	}

	@GetMapping("/notifications/{id}/payload")
	String payload(@PathVariable long id, Model model) {
		String payload = this.notifications.findPayload(id)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
		model.addAttribute("payload", this.json.pretty(payload));
		return "notifications :: payload";
	}

}
