package dev.alertops.rule;

import dev.alertops.alert.AccessScope;
import dev.alertops.matcher.MatchOp;
import dev.alertops.matcher.MatcherRow;
import dev.alertops.support.Htmx;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * Rules page. The editor is loaded and submitted with HTMX; a successful save triggers a
 * full page reload via {@code HX-Redirect}.
 */
@Controller
class RuleController {

	private final RuleService rules;

	RuleController(RuleService rules) {
		this.rules = rules;
	}

	@GetMapping("/rules")
	String list(Model model) {
		model.addAttribute("rules", this.rules.findAll());
		model.addAttribute("ops", MatchOp.values());
		return "rules";
	}

	@GetMapping("/rules/new")
	String newRule(Model model) {
		return editor(model, RuleForm.empty());
	}

	@GetMapping("/rules/{id}/edit")
	String edit(@PathVariable long id, Model model) {
		HandlingRule rule = this.rules.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
		return editor(model, RuleForm.from(rule));
	}

	@GetMapping("/rules/matcher-row")
	String matcherRow(@RequestParam int index, Model model) {
		model.addAttribute("index", index);
		model.addAttribute("row", new MatcherRow("", MatchOp.EQUAL.symbol(), ""));
		model.addAttribute("ops", MatchOp.values());
		return "rules :: matcher-row";
	}

	@PostMapping("/rules/preview")
	String preview(@ModelAttribute("rule") RuleForm form, AccessScope scope, Model model) {
		model.addAttribute("preview", this.rules.preview(form, scope));
		return "rules :: preview";
	}

	@PostMapping({ "/rules", "/rules/{id}" })
	String save(@PathVariable(required = false) Long id, @Valid @ModelAttribute("rule") RuleForm form,
			BindingResult result, Authentication authentication, Model model, HttpServletResponse response) {
		form.setId(id);
		this.rules.validate(form, result);
		if (!result.hasErrors()) {
			try {
				if (id == null) {
					this.rules.create(form, authentication.getName());
				}
				else {
					this.rules.update(id, form, authentication.getName());
				}
				Htmx.redirect(response, "/rules");
				return "fragments :: empty";
			}
			catch (RuleService.DuplicateRuleNameException ex) {
				result.rejectValue("name", "duplicate", ex.getMessage());
			}
			catch (RuleService.RuleNotFoundException ex) {
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
			}
		}
		model.addAttribute("ops", MatchOp.values());
		return "rules :: editor";
	}

	@DeleteMapping("/rules/{id}")
	String delete(@PathVariable long id, HttpServletResponse response) {
		try {
			this.rules.delete(id);
		}
		catch (RuleService.RuleNotFoundException ex) {
			// already gone
		}
		Htmx.redirect(response, "/rules");
		return "fragments :: empty";
	}

	@PostMapping("/rules/reapply")
	String reapply(Model model) {
		model.addAttribute("reapplied", this.rules.reapply());
		return "rules :: reapplied";
	}

	private String editor(Model model, RuleForm form) {
		model.addAttribute("rule", form);
		model.addAttribute("ops", MatchOp.values());
		return "rules :: editor";
	}

}
