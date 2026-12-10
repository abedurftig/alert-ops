package dev.alertops.rule;

import dev.alertops.matcher.Matcher;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * Evaluates the enabled handling rules (first match by priority wins) against alert
 * labels. Compiled rules are cached; the cache is invalidated on local rule changes and
 * refreshed periodically so that multiple instances converge.
 */
@Component
public class RuleMatcher {

	private static final Duration MAX_AGE = Duration.ofSeconds(30);

	private final RuleRepository repository;

	private final Clock clock;

	private volatile Snapshot snapshot;

	public RuleMatcher(RuleRepository repository, Clock clock) {
		this.repository = repository;
		this.clock = clock;
	}

	public RuleMatch match(Map<String, String> labels) {
		for (CompiledRule rule : rules()) {
			if (rule.matches(labels)) {
				return rule.toMatch();
			}
		}
		return RuleMatch.DEFAULT;
	}

	public void invalidate() {
		this.snapshot = null;
	}

	private List<CompiledRule> rules() {
		Snapshot current = this.snapshot;
		Instant now = this.clock.instant();
		if (current == null || current.loadedAt().plus(MAX_AGE).isBefore(now)) {
			current = new Snapshot(this.repository.findEnabled().stream().map(CompiledRule::of).toList(), now);
			this.snapshot = current;
		}
		return current.rules();
	}

	private record Snapshot(List<CompiledRule> rules, Instant loadedAt) {
	}

	public record CompiledRule(HandlingRule rule, List<Matcher.Compiled> matchers) {

		public static CompiledRule of(HandlingRule rule) {
			return new CompiledRule(rule, rule.matchers().stream().map(Matcher::compile).toList());
		}

		public boolean matches(Map<String, String> labels) {
			return this.matchers.stream().allMatch(m -> m.test(labels));
		}

		RuleMatch toMatch() {
			return new RuleMatch(this.rule.id(), this.rule.name(), this.rule.groupBy(), this.rule.sticky());
		}

	}

}
