package dev.alertops.rule;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

import dev.alertops.alert.AccessScope;
import dev.alertops.alert.AlertRepository;
import dev.alertops.alert.AlertRepository.LabelSample;
import dev.alertops.config.AlertOpsProperties;
import dev.alertops.support.Labels;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.Errors;

@Service
public class RuleService {

	private static final Logger log = LoggerFactory.getLogger(RuleService.class);

	private static final Duration PREVIEW_WINDOW = Duration.ofDays(7);

	private static final int SAMPLE_LIMIT = 50_000;

	private final RuleRepository rules;

	private final AlertRepository alerts;

	private final RuleMatcher matcher;

	private final Clock clock;

	private final Duration reapplyWindow;

	public RuleService(RuleRepository rules, AlertRepository alerts, RuleMatcher matcher, Clock clock,
			AlertOpsProperties properties) {
		this.rules = rules;
		this.alerts = alerts;
		this.matcher = matcher;
		this.clock = clock;
		this.reapplyWindow = properties.rules().reapplyWindow();
	}

	public List<HandlingRule> findAll() {
		return this.rules.findAll();
	}

	public Optional<HandlingRule> find(long id) {
		return this.rules.findById(id);
	}

	/**
	 * Validates what bean validation cannot: label names, operators and regex syntax.
	 */
	public void validate(RuleForm form, Errors errors) {
		List<String> groupBy = form.groupByList();
		if (groupBy.isEmpty() && !errors.hasFieldErrors("groupBy")) {
			errors.rejectValue("groupBy", "required", "At least one label is required");
		}
		groupBy.stream()
			.filter(l -> !Labels.isValidName(l))
			.findFirst()
			.ifPresent(l -> errors.rejectValue("groupBy", "invalid", "Invalid label name: " + l));
		List<RuleForm.MatcherRow> rows = form.getMatchers();
		for (int i = 0; i < rows.size(); i++) {
			RuleForm.MatcherRow row = rows.get(i);
			if (row == null || row.getLabel() == null || row.getLabel().isBlank()) {
				continue;
			}
			String field = "matchers[" + i + "]";
			String prefix = "Matcher on '" + row.getLabel().trim() + "': ";
			if (!Labels.isValidName(row.getLabel().trim())) {
				errors.rejectValue(field + ".label", "invalid", prefix + "invalid label name");
			}
			MatchOp op;
			try {
				op = MatchOp.fromSymbol(row.getOp());
			}
			catch (IllegalArgumentException ex) {
				errors.rejectValue(field + ".op", "invalid", prefix + "invalid operator");
				continue;
			}
			if (op.isRegex()) {
				try {
					new Matcher(row.getLabel(), op, row.getValue()).compile();
				}
				catch (PatternSyntaxException ex) {
					errors.rejectValue(field + ".value", "invalid", prefix + "invalid regex (" + ex.getDescription() + ")");
				}
			}
		}
	}

	@Transactional
	public long create(RuleForm form, String user) {
		long id = save(() -> this.rules.insert(form.toRule(user), this.clock.instant()));
		reapply();
		return id;
	}

	@Transactional
	public void update(long id, RuleForm form, String user) {
		form.setId(id);
		boolean updated = save(() -> this.rules.update(form.toRule(user), this.clock.instant()));
		if (!updated) {
			throw new RuleNotFoundException(id);
		}
		reapply();
	}

	@Transactional
	public void delete(long id) {
		if (!this.rules.delete(id)) {
			throw new RuleNotFoundException(id);
		}
		reapply();
	}

	/**
	 * Re-evaluates the rule assignment of occurrences that started within the configured
	 * window, so aggregations reflect the current rules. The state of closed occurrences
	 * is never changed.
	 * @return the number of occurrences that were re-assigned
	 */
	@Transactional
	public int reapply() {
		this.matcher.invalidate();
		Instant since = this.clock.instant().minus(this.reapplyWindow);
		int changed = 0;
		for (LabelSample sample : this.alerts.findLabelsSince(since, AccessScope.UNRESTRICTED, SAMPLE_LIMIT)) {
			RuleMatch match = this.matcher.match(sample.labels());
			if (!Objects.equals(match.ruleId(), sample.ruleId())) {
				this.alerts.reassignRule(sample.id(), match.ruleId(), match.sticky());
				changed++;
			}
		}
		log.info("Re-applied handling rules to occurrences since {}: {} re-assigned", since, changed);
		return changed;
	}

	/**
	 * Shows which recent occurrences the (unsaved) rule's matchers would select. Priority
	 * is ignored here: the preview answers "what does this rule match". Only occurrences in
	 * the user's access scope are considered.
	 */
	public RulePreview preview(RuleForm form, AccessScope scope) {
		List<Matcher.Compiled> compiled;
		try {
			compiled = form.toMatchers().stream().map(Matcher::compile).toList();
		}
		catch (IllegalArgumentException ex) {
			return RulePreview.error(ex.getMessage());
		}
		List<String> groupBy = form.groupByList().stream().filter(Labels::isValidName).toList();
		List<LabelSample> samples = this.alerts.findLabelsSince(this.clock.instant().minus(PREVIEW_WINDOW),
				scope, SAMPLE_LIMIT);
		List<LabelSample> matched = samples.stream()
			.filter(s -> compiled.stream().allMatch(m -> m.test(s.labels())))
			.toList();
		Map<String, Long> byAlertname = matched.stream()
			.collect(Collectors.groupingBy(LabelSample::alertname, Collectors.counting()));
		Map<String, Long> topAlertnames = byAlertname.entrySet()
			.stream()
			.sorted(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()))
			.limit(10)
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
		long groups = matched.stream()
			.map(s -> groupBy.stream().map(l -> s.labels().getOrDefault(l, "")).toList())
			.distinct()
			.count();
		return new RulePreview(null, samples.size(), matched.size(), groups, topAlertnames, PREVIEW_WINDOW);
	}

	private <T> T save(java.util.function.Supplier<T> action) {
		try {
			return action.get();
		}
		catch (DuplicateKeyException ex) {
			throw new DuplicateRuleNameException();
		}
	}

	public record RulePreview(String error, int total, int matched, long groups, Map<String, Long> topAlertnames,
			Duration window) {

		static RulePreview error(String message) {
			return new RulePreview(message, 0, 0, 0, Map.of(), PREVIEW_WINDOW);
		}

		public long windowDays() {
			return this.window.toDays();
		}

	}

	public static class RuleNotFoundException extends RuntimeException {

		public RuleNotFoundException(long id) {
			super("Rule " + id + " not found");
		}

	}

	public static class DuplicateRuleNameException extends RuntimeException {

		public DuplicateRuleNameException() {
			super("A rule with this name already exists");
		}

	}

}
