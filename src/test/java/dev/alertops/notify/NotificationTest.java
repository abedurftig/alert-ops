package dev.alertops.notify;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import dev.alertops.rule.RuleMatch;
import dev.alertops.support.Durations;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationTest {

	@Test
	void backoffDoublesUpToOneHour() {
		assertThat(NotificationDispatcher.backoff(1)).isEqualTo(Duration.ofSeconds(30));
		assertThat(NotificationDispatcher.backoff(2)).isEqualTo(Duration.ofMinutes(1));
		assertThat(NotificationDispatcher.backoff(4)).isEqualTo(Duration.ofMinutes(4));
		assertThat(NotificationDispatcher.backoff(10)).isEqualTo(Duration.ofHours(1));
		assertThat(NotificationDispatcher.backoff(100)).isEqualTo(Duration.ofHours(1));
	}

	@Test
	void groupKeyUsesRuleAndGroupByValues() {
		Map<String, String> labels = Map.of("alertname", "A", "namespace", "mine", "pod", "p1");
		assertThat(NotificationPlanner.groupKey(RuleMatch.DEFAULT, labels)).isEqualTo("rule:default|alertname=A");
		RuleMatch rule = new RuleMatch(7L, "r", List.of("alertname", "namespace", "container"), true);
		assertThat(NotificationPlanner.groupKey(rule, labels)).isEqualTo("rule:7|alertname=A|namespace=mine|container=");
	}

	@Test
	void durationsRoundTrip() {
		assertThat(Durations.format(Duration.ofDays(2))).isEqualTo("2d");
		assertThat(Durations.format(Duration.ofHours(36))).isEqualTo("36h");
		assertThat(Durations.format(Duration.ofMinutes(90))).isEqualTo("90m");
		assertThat(Durations.format(null)).isEmpty();
		assertThat(Durations.parse(Durations.format(Duration.ofHours(4)))).isEqualTo(Duration.ofHours(4));
	}

	@Test
	void flapModeDisablesRepeatAndResolved() {
		Notification plain = notification(null, null);
		assertThat(plain.repeats()).isTrue();
		assertThat(plain.sendsResolved()).isTrue();
		assertThat(plain.triggersText()).isEqualTo("every firing · repeat every 4h · resolved");
		Notification flapping = notification(5, Duration.ofHours(2));
		assertThat(flapping.repeats()).isFalse();
		assertThat(flapping.sendsResolved()).isFalse();
		assertThat(flapping.triggersText()).isEqualTo("flapping: 5× in 2h per group");
	}

	@Test
	void emailRecipientsAreSplit() {
		NotificationOutput output = new NotificationOutput(NotificationOutput.Type.EMAIL, " a@x.io, b@x.io;c@x.io ");
		assertThat(output.recipients()).containsExactly("a@x.io", "b@x.io", "c@x.io");
	}

	private static Notification notification(Integer flapCount, Duration flapWindow) {
		return new Notification(1L, "n", true, List.of(),
				List.of(new NotificationOutput(NotificationOutput.Type.TEAMS, "ops")), Duration.ofHours(4), true,
				flapCount, flapWindow, "u", null, null, null);
	}

}
