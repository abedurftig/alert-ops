package dev.alertops.notify;

import java.util.LinkedHashMap;
import java.util.Map;

import dev.alertops.alert.AccessScope;
import dev.alertops.matcher.MatchOp;
import dev.alertops.matcher.MatcherRow;
import dev.alertops.support.LocalPaths;
import jakarta.validation.Valid;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Notifications tab: the notifications, recent deliveries and the form to create or edit a
 * notification. The form can be pre-filled with label values ({@code l.<label>=value}),
 * e.g. from an aggregation group.
 */
@Controller
class NotificationController {

	private static final String LABEL_PARAM_PREFIX = "l.";

	private final NotificationService notifications;

	NotificationController(NotificationService notifications) {
		this.notifications = notifications;
	}

	@GetMapping("/notifications")
	String list(AccessScope scope, Model model) {
		model.addAttribute("notifications", this.notifications.findVisible(scope));
		model.addAttribute("deliveries", this.notifications.recentDeliveries(scope));
		return "notifications";
	}

	@GetMapping("/notifications/new")
	String newNotification(@RequestParam Map<String, String> params, @RequestParam(required = false) String back,
			Model model) {
		Map<String, String> labels = new LinkedHashMap<>();
		params.forEach((name, value) -> {
			if (name.startsWith(LABEL_PARAM_PREFIX)) {
				labels.put(name.substring(LABEL_PARAM_PREFIX.length()), value);
			}
		});
		return form(model, NotificationForm.of(labels), back);
	}

	@GetMapping("/notifications/{id}/edit")
	String edit(@PathVariable long id, AccessScope scope, Model model) {
		return form(model, NotificationForm.from(this.notifications.find(id, scope)), null);
	}

	@GetMapping("/notifications/matcher-row")
	String matcherRow(@RequestParam int index, Model model) {
		model.addAttribute("index", index);
		model.addAttribute("row", new MatcherRow("", MatchOp.EQUAL.symbol(), ""));
		model.addAttribute("ops", MatchOp.values());
		return "rules :: matcher-row";
	}

	@PostMapping({ "/notifications", "/notifications/{id}" })
	String save(@PathVariable(required = false) Long id, @Valid @ModelAttribute("notification") NotificationForm form,
			BindingResult result, @RequestParam(required = false) String back, AccessScope scope,
			Authentication authentication, Model model, RedirectAttributes redirect) {
		form.setId(id);
		if (id != null) {
			this.notifications.find(id, scope);
		}
		this.notifications.validate(form, scope, result);
		if (!result.hasErrors()) {
			try {
				if (id == null) {
					this.notifications.create(form, authentication.getName());
					redirect.addFlashAttribute("flash", "Notification '" + form.getName().strip() + "' created.");
				}
				else {
					this.notifications.update(id, form, scope, authentication.getName());
					redirect.addFlashAttribute("flash", "Notification '" + form.getName().strip() + "' updated.");
				}
				return "redirect:" + (LocalPaths.isLocal(back) ? back : "/notifications");
			}
			catch (NotificationService.DuplicateNameException ex) {
				result.rejectValue("name", "duplicate", ex.getMessage());
			}
		}
		return form(model, form, back);
	}

	@PostMapping("/notifications/{id}/enabled")
	String setEnabled(@PathVariable long id, @RequestParam boolean enabled, AccessScope scope,
			Authentication authentication, RedirectAttributes redirect) {
		Notification n = this.notifications.setEnabled(id, enabled, scope, authentication.getName());
		redirect.addFlashAttribute("flash",
				"Notification '" + n.name() + "' " + (enabled ? "enabled." : "disabled (muted)."));
		return "redirect:/notifications";
	}

	@PostMapping("/notifications/{id}/delete")
	String delete(@PathVariable long id, AccessScope scope, Authentication authentication,
			RedirectAttributes redirect) {
		Notification n = this.notifications.delete(id, scope, authentication.getName());
		redirect.addFlashAttribute("flash", "Notification '" + n.name() + "' deleted.");
		return "redirect:/notifications";
	}

	private String form(Model model, NotificationForm form, String back) {
		model.addAttribute("notification", form);
		model.addAttribute("ops", MatchOp.values());
		model.addAttribute("back", LocalPaths.isLocal(back) ? back : null);
		return "notification-form";
	}

}
