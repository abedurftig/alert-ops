package dev.alertops.rule;

import dev.alertops.matcher.MatchOp;
import dev.alertops.matcher.Matcher;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class RuleMatcherTest {

	private static final Map<String, String> LABELS = Map.of("alertname", "KubePodCrashLooping", "namespace",
			"payments-prod", "container", "api");

	@Test
	void equalAndNotEqual() {
		assertThat(test(new Matcher("namespace", MatchOp.EQUAL, "payments-prod"))).isTrue();
		assertThat(test(new Matcher("namespace", MatchOp.EQUAL, "payments"))).isFalse();
		assertThat(test(new Matcher("namespace", MatchOp.NOT_EQUAL, "payments"))).isTrue();
		assertThat(test(new Matcher("namespace", MatchOp.NOT_EQUAL, "payments-prod"))).isFalse();
	}

	@Test
	void regexesAreAnchored() {
		assertThat(test(new Matcher("namespace", MatchOp.REGEX, "payments-.*"))).isTrue();
		assertThat(test(new Matcher("namespace", MatchOp.REGEX, "payments"))).isFalse();
		assertThat(test(new Matcher("namespace", MatchOp.REGEX, "prod"))).isFalse();
		assertThat(test(new Matcher("alertname", MatchOp.REGEX, "Foo|KubePod.*"))).isTrue();
		assertThat(test(new Matcher("namespace", MatchOp.NOT_REGEX, ".*-dev"))).isTrue();
		assertThat(test(new Matcher("namespace", MatchOp.NOT_REGEX, ".*-prod"))).isFalse();
	}

	@Test
	void missingLabelIsTreatedAsEmpty() {
		assertThat(test(new Matcher("team", MatchOp.EQUAL, ""))).isTrue();
		assertThat(test(new Matcher("team", MatchOp.NOT_EQUAL, "core"))).isTrue();
		assertThat(test(new Matcher("team", MatchOp.REGEX, ".*"))).isTrue();
		assertThat(test(new Matcher("team", MatchOp.REGEX, ".+"))).isFalse();
	}

	@Test
	void firstEnabledRuleByPriorityWins() {
		HandlingRule broad = rule(1L, "broad", List.of(new Matcher("namespace", MatchOp.REGEX, "payments-.*")),
				false);
		HandlingRule specific = rule(2L, "specific",
				List.of(new Matcher("alertname", MatchOp.EQUAL, "KubePodCrashLooping")), true);
		// repository returns enabled rules ordered by priority
		RuleMatcher matcher = matcher(List.of(specific, broad));

		RuleMatch match = matcher.match(LABELS);

		assertThat(match.ruleId()).isEqualTo(2L);
		assertThat(match.sticky()).isTrue();
		assertThat(match.groupBy()).containsExactly("alertname", "namespace", "container");
	}

	@Test
	void allMatchersMustMatch() {
		HandlingRule rule = rule(1L, "both", List.of(new Matcher("namespace", MatchOp.REGEX, "payments-.*"),
				new Matcher("container", MatchOp.EQUAL, "worker")), false);

		assertThat(matcher(List.of(rule)).match(LABELS)).isEqualTo(RuleMatch.DEFAULT);
	}

	@Test
	void fallsBackToDefaultRule() {
		RuleMatch match = matcher(List.of()).match(LABELS);

		assertThat(match.isDefault()).isTrue();
		assertThat(match.sticky()).isFalse();
		assertThat(match.groupBy()).containsExactly("alertname");
	}

	@Test
	void ruleWithoutMatchersMatchesEverything() {
		HandlingRule catchAll = rule(9L, "catch-all", List.of(), false);

		assertThat(matcher(List.of(catchAll)).match(Map.of("alertname", "X")).ruleId()).isEqualTo(9L);
	}

	private static boolean test(Matcher matcher) {
		return matcher.compile().test(LABELS);
	}

	private static RuleMatcher matcher(List<HandlingRule> rules) {
		RuleRepository repository = mock(RuleRepository.class);
		given(repository.findEnabled()).willReturn(rules);
		return new RuleMatcher(repository, Clock.systemUTC());
	}

	private static HandlingRule rule(long id, String name, List<Matcher> matchers, boolean sticky) {
		return new HandlingRule(id, name, null, 100, true, matchers, List.of("alertname", "namespace", "container"),
				sticky, null, null, null);
	}

}
