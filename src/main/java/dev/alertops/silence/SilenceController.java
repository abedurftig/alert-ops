package dev.alertops.silence;

import java.util.LinkedHashMap;
import java.util.Map;

import dev.alertops.alert.AccessScope;
import dev.alertops.rule.MatchOp;
import dev.alertops.rule.RuleForm;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Silences tab and the form to create a silence. The form can be pre-filled with label
 * values ({@code l.<label>=value}), e.g. from an aggregation group.
 */
@Controller
class SilenceController {

	private static final String LABEL_PARAM_PREFIX = "l.";

	private final SilenceService silences;

	SilenceController(SilenceService silences) {
		this.silences = silences;
	}

	@GetMapping("/silences")
	String list(AccessScope scope, Model model) {
		model.addAttribute("overview", this.silences.overview(scope));
		return "silences";
	}

	@GetMapping("/silences/new")
	String newSilence(@RequestParam Map<String, String> params, @RequestParam(required = false) String back,
			Model model) {
		Map<String, String> labels = new LinkedHashMap<>();
		params.forEach((name, value) -> {
			if (name.startsWith(LABEL_PARAM_PREFIX)) {
				labels.put(name.substring(LABEL_PARAM_PREFIX.length()), value);
			}
		});
		return form(model, SilenceForm.of(labels), back);
	}

	@GetMapping("/silences/matcher-row")
	String matcherRow(@RequestParam int index, Model model) {
		model.addAttribute("index", index);
		model.addAttribute("row", new RuleForm.MatcherRow("", MatchOp.EQUAL.symbol(), ""));
		model.addAttribute("ops", MatchOp.values());
		return "rules :: matcher-row";
	}

	@GetMapping("/silences/{id}/edit")
	String edit(@PathVariable long id, AccessScope scope, Model model, RedirectAttributes redirect) {
		try {
			Silence silence = this.silences.findEditable(id, scope);
			model.addAttribute("editing", silence);
			return form(model, SilenceForm.from(silence), null);
		}
		catch (SilenceService.SilenceNotFoundException ex) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
		}
		catch (SilenceService.SilenceEndedException ex) {
			redirect.addFlashAttribute("flash", ex.getMessage());
			return "redirect:/silences";
		}
	}

	@PostMapping("/silences/{id}")
	String update(@PathVariable long id, @Valid @ModelAttribute("silence") SilenceForm form, BindingResult result,
			AccessScope scope, Authentication authentication, Model model, RedirectAttributes redirect) {
		form.setId(id);
		try {
			Silence silence = this.silences.findEditable(id, scope);
			this.silences.validate(form, scope, result);
			if (result.hasErrors()) {
				model.addAttribute("editing", silence);
				return form(model, form, null);
			}
			this.silences.update(id, form, scope, authentication.getName());
			redirect.addFlashAttribute("flash", "Silence #" + id + " updated.");
		}
		catch (SilenceService.SilenceNotFoundException ex) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
		}
		catch (SilenceService.SilenceEndedException ex) {
			redirect.addFlashAttribute("flash", ex.getMessage());
		}
		return "redirect:/silences";
	}

	@PostMapping("/silences")
	String create(@Valid @ModelAttribute("silence") SilenceForm form, BindingResult result,
			@RequestParam(required = false) String back, AccessScope scope, Authentication authentication,
			Model model, RedirectAttributes redirect) {
		form.setId(null);
		this.silences.validate(form, scope, result);
		if (result.hasErrors()) {
			return form(model, form, back);
		}
		long id = this.silences.create(form, authentication.getName());
		redirect.addFlashAttribute("flash", "Silence #" + id + " created.");
		return "redirect:" + (isLocalPath(back) ? back : "/silences");
	}

	@PostMapping("/silences/{id}/expire")
	String expire(@PathVariable long id, AccessScope scope, Authentication authentication,
			RedirectAttributes redirect) {
		try {
			boolean expired = this.silences.expire(id, scope, authentication.getName());
			redirect.addFlashAttribute("flash", expired ? "Silence #" + id + " expired." : "Silence #" + id + " had already ended.");
		}
		catch (SilenceService.SilenceNotFoundException ex) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
		}
		return "redirect:/silences";
	}

	private String form(Model model, SilenceForm form, String back) {
		model.addAttribute("silence", form);
		model.addAttribute("ops", MatchOp.values());
		model.addAttribute("durations", this.silences.durations());
		model.addAttribute("maxDays", this.silences.maxDuration().toDays());
		model.addAttribute("back", isLocalPath(back) ? back : null);
		return "silence-form";
	}

	/** Only paths on this server are followed after saving (no open redirect). */
	static boolean isLocalPath(String path) {
		return path != null && path.startsWith("/") && !path.startsWith("//") && !path.contains("\\")
				&& path.chars().noneMatch(Character::isISOControl);
	}

}
