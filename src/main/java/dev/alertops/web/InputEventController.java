package dev.alertops.web;

import java.util.List;

import dev.alertops.alert.AccessScope;
import dev.alertops.ingest.InputEventRepository.InputEventSummary;
import dev.alertops.ingest.InputEventRepository;
import dev.alertops.support.Htmx;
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
class InputEventController {

	private static final int PAGE_SIZE = 50;

	private final InputEventRepository inputEvents;

	private final Json json;

	InputEventController(InputEventRepository inputEvents, Json json) {
		this.inputEvents = inputEvents;
		this.json = json;
	}

	@GetMapping("/events")
	String list(@RequestParam(required = false) Long before, AccessScope scope, HttpServletRequest request,
			Model model) {
		List<InputEventSummary> page = this.inputEvents.findPage(before, scope, PAGE_SIZE);
		model.addAttribute("events", page);
		model.addAttribute("nextBefore", (page.size() == PAGE_SIZE) ? page.getLast().id() : null);
		return Htmx.isHtmx(request) ? "events :: rows" : "events";
	}

	@GetMapping("/events/{id}/payload")
	String payload(@PathVariable long id, AccessScope scope, Model model) {
		String payload = this.inputEvents.findPayload(id, scope)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
		model.addAttribute("payload", this.json.pretty(payload));
		return "events :: payload";
	}

}
