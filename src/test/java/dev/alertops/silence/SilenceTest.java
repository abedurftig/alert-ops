package dev.alertops.silence;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.alertops.alert.AccessScope;
import dev.alertops.rule.MatchOp;
import dev.alertops.rule.Matcher;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SilenceTest {

	private static final Matcher ALERT_ONE = new Matcher("alertname", MatchOp.EQUAL, "alert-one");

	private static final Matcher CLUSTER_TEST = new Matcher("cluster", MatchOp.EQUAL, "test");

	private static final Matcher NAMESPACE_MINE = new Matcher("namespace", MatchOp.EQUAL, "mine");

	@Test
	void groupIsSilencedWhenAllMatchersMatchItsLabelsIgnoringExtraGroupLabels() {
		Silence.Compiled silence = silence(ALERT_ONE, CLUSTER_TEST, NAMESPACE_MINE);
		assertThat(silence.matchesGroup(Map.of("alertname", "alert-one", "cluster", "test", "namespace", "mine",
				"job", "app-one")))
			.isTrue();
		assertThat(silence.matchesGroup(Map.of("alertname", "alert-one", "cluster", "test", "namespace", "other",
				"job", "app-one")))
			.isFalse();
	}

	@Test
	void groupIsNotSilencedByMatcherOnLabelOutsideTheGroup() {
		Silence.Compiled silence = silence(ALERT_ONE, new Matcher("pod", MatchOp.EQUAL, "api-1"));
		assertThat(silence.matchesGroup(Map.of("alertname", "alert-one", "namespace", "mine"))).isFalse();
		// a negative matcher must not match just because the label is absent from the group key
		assertThat(silence(ALERT_ONE, new Matcher("pod", MatchOp.NOT_EQUAL, "api-1"))
			.matchesGroup(Map.of("alertname", "alert-one"))).isFalse();
		// the alert itself has the label and is silenced
		assertThat(silence.matchesAlert(Map.of("alertname", "alert-one", "namespace", "mine", "pod", "api-1")))
			.isTrue();
	}

	@Test
	void emptyGroupValueMatchesEqualityOnEmptyString() {
		// group labels absent on the alerts are "" in the group key
		Silence.Compiled silence = silence(ALERT_ONE, new Matcher("container", MatchOp.EQUAL, ""));
		assertThat(silence.matchesGroup(Map.of("alertname", "alert-one", "container", ""))).isTrue();
	}

	@Test
	void alertMatchingUsesAllLabelsAndRegexes() {
		Silence.Compiled silence = silence(new Matcher("alertname", MatchOp.REGEX, "alert-.*"), NAMESPACE_MINE);
		assertThat(silence.matchesAlert(Map.of("alertname", "alert-two", "namespace", "mine", "pod", "x"))).isTrue();
		assertThat(silence.matchesAlert(Map.of("alertname", "other", "namespace", "mine"))).isFalse();
	}

	@Test
	void activeWindow() {
		Instant now = Instant.parse("2026-12-08T10:00:00Z");
		Silence s = new Silence(1L, List.of(ALERT_ONE), now.minusSeconds(60), now.plusSeconds(60), "c", "u", now,
				null, null, null, null);
		assertThat(s.isActive(now)).isTrue();
		assertThat(s.isActive(now.plusSeconds(60))).isFalse();
		assertThat(s.isExpired(now.plusSeconds(60))).isTrue();
		assertThat(s.isPending(now.minusSeconds(61))).isTrue();
	}

	@Test
	void scopeRequiresPinnedClusterAndNamespace() {
		AccessScope scope = new AccessScope(Set.of("test"), Set.of("mine"));
		assertThat(SilenceService.isWithin(scope, List.of(ALERT_ONE, CLUSTER_TEST, NAMESPACE_MINE))).isTrue();
		assertThat(SilenceService.isWithin(scope, List.of(ALERT_ONE, NAMESPACE_MINE))).isFalse();
		assertThat(SilenceService.isWithin(scope,
				List.of(ALERT_ONE, CLUSTER_TEST, new Matcher("namespace", MatchOp.EQUAL, "other"))))
			.isFalse();
		assertThat(SilenceService.isWithin(scope,
				List.of(ALERT_ONE, CLUSTER_TEST, new Matcher("namespace", MatchOp.REGEX, "mine|other"))))
			.isFalse();
		assertThat(SilenceService.isWithin(new AccessScope(Set.of(), Set.of("mine")),
				List.of(ALERT_ONE, NAMESPACE_MINE)))
			.isTrue();
		assertThat(SilenceService.isWithin(AccessScope.UNRESTRICTED, List.of(ALERT_ONE))).isTrue();
	}

	@Test
	void parsesDurations() {
		assertThat(SilenceForm.parseDuration("90m")).isEqualTo(Duration.ofMinutes(90));
		assertThat(SilenceForm.parseDuration(" 4h ")).isEqualTo(Duration.ofHours(4));
		assertThat(SilenceForm.parseDuration("7d")).isEqualTo(Duration.ofDays(7));
		assertThat(SilenceForm.parseDuration("forever")).isNull();
		assertThat(SilenceForm.parseDuration("1w")).isNull();
	}

	@Test
	void onlyLocalPathsAreFollowedAfterSaving() {
		assertThat(SilenceController.isLocalPath("/aggregations/group?rule=all")).isTrue();
		assertThat(SilenceController.isLocalPath("//evil.example")).isFalse();
		assertThat(SilenceController.isLocalPath("https://evil.example")).isFalse();
		assertThat(SilenceController.isLocalPath("/\\evil.example")).isFalse();
		assertThat(SilenceController.isLocalPath(null)).isFalse();
	}

	private static Silence.Compiled silence(Matcher... matchers) {
		Instant now = Instant.now();
		return new Silence(1L, List.of(matchers), now, now.plusSeconds(3600), "c", "u", now, null, null, null, null)
			.compile();
	}

}
