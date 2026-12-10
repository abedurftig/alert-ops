package dev.alertops.ingest;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import dev.alertops.IntegrationTest;
import dev.alertops.aggregate.AggregationGroup;
import dev.alertops.aggregate.AggregationQuery;
import dev.alertops.aggregate.AggregationService;
import dev.alertops.aggregate.RuleScope;
import dev.alertops.aggregate.TimeWindow;
import dev.alertops.alert.AlertEvent;
import dev.alertops.alert.AlertOccurrence;
import dev.alertops.alert.AlertRepository;
import dev.alertops.alert.AlertState;
import dev.alertops.alert.ManualResolveService;
import dev.alertops.matcher.MatchOp;
import dev.alertops.matcher.MatcherRow;
import dev.alertops.rule.RuleForm;
import dev.alertops.rule.RuleService;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AlertLifecycleIntegrationTest extends IntegrationTest {

	private static final Map<String, String> CRASHLOOP = Map.of("alertname", "KubePodCrashLooping", "namespace",
			"payments", "container", "api", "pod", "api-1", "severity", "warning");

	@Autowired
	private AlertRepository alerts;

	@Autowired
	private AggregationService aggregations;

	@Autowired
	private RuleService rules;

	@Autowired
	private ManualResolveService resolveService;

	@Test
	void webhookRequiresToken() throws Exception {
		this.mvc
			.perform(post(WEBHOOK).contentType(MediaType.APPLICATION_JSON)
				.content(payload("firing", CRASHLOOP, Instant.now())))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void webhookRequiresIngestRole() throws Exception {
		this.mvc
			.perform(post(WEBHOOK).contentType(MediaType.APPLICATION_JSON)
				.content(payload("firing", CRASHLOOP, Instant.now()))
				.with(jwt().authorities(new SimpleGrantedAuthority("ROLE_viewer"))))
			.andExpect(status().isForbidden());
	}

	@Test
	void webhookRejectsInvalidPayload() throws Exception {
		postWebhook("{\"version\":\"4\"}").andExpect(status().isBadRequest());
		postWebhook("not json").andExpect(status().isBadRequest());
	}

	@Test
	void fireRepeatResolveIsOneOccurrence() throws Exception {
		Instant startsAt = Instant.now().minus(Duration.ofMinutes(10)).truncatedTo(ChronoUnit.MILLIS);

		postWebhook(payload("firing", CRASHLOOP, startsAt)).andExpect(status().isOk())
			.andExpect(jsonPath("$.firing").value(1));
		send("firing", CRASHLOOP, startsAt); // repeat_interval re-notification
		send("resolved", CRASHLOOP, startsAt);
		send("resolved", CRASHLOOP, startsAt); // webhook retry

		List<AlertOccurrence> all = this.alerts.findByFingerprint(fingerprintOf(), 10);
		assertThat(all).hasSize(1);
		AlertOccurrence occurrence = all.getFirst();
		assertThat(occurrence.state()).isEqualTo(AlertState.RESOLVED);
		assertThat(occurrence.eventCount()).isEqualTo(4);
		assertThat(occurrence.startsAt()).isEqualTo(startsAt);
		assertThat(occurrence.endsAt()).isEqualTo(startsAt.plusSeconds(300));
		assertThat(this.alerts.findEvents(occurrence.id())).extracting(AlertEvent::type)
			.containsExactly(AlertEvent.Type.FIRING, AlertEvent.Type.FIRING, AlertEvent.Type.RESOLVED,
					AlertEvent.Type.RESOLVED);
		assertThat(this.jdbc.sql("select count(*) from input_event").query(Long.class).single()).isEqualTo(4);
	}

	@Test
	void flappingAlertIsCountedPerGroup() throws Exception {
		Instant base = Instant.now().minus(Duration.ofHours(12)).truncatedTo(ChronoUnit.SECONDS);
		for (int i = 0; i < 5; i++) {
			Instant startsAt = base.plus(Duration.ofMinutes(30L * i));
			send("firing", CRASHLOOP, startsAt);
			send("resolved", CRASHLOOP, startsAt);
		}
		// a different pod of the same container belongs to the same group
		Map<String, String> otherPod = new java.util.HashMap<>(CRASHLOOP);
		otherPod.put("pod", "api-2");
		send("firing", otherPod, base.plus(Duration.ofHours(4)));
		// a different container is a different group
		Map<String, String> worker = new java.util.HashMap<>(CRASHLOOP);
		worker.put("container", "worker");
		send("firing", worker, base);
		// outside of the 24h window
		send("firing", CRASHLOOP, Instant.now().minus(Duration.ofDays(2)));

		var result = this.aggregations.aggregate(new AggregationQuery(RuleScope.ALL, TimeWindow.LAST_24H,
				List.of("alertname", "namespace", "container")));

		assertThat(result.groups()).hasSize(2);
		AggregationGroup api = result.groups().getFirst();
		assertThat(api.labels()).containsExactly(Map.entry("alertname", "KubePodCrashLooping"),
				Map.entry("namespace", "payments"), Map.entry("container", "api"));
		assertThat(api.fireCount()).isEqualTo(6);
		assertThat(api.firesPer24h()).isEqualTo(6.0);
		assertThat(api.firingNow()).isEqualTo(1);
		assertThat(api.sparkline().bars().stream().mapToLong(b -> b.count()).sum()).isEqualTo(6);
		assertThat(result.groups().get(1).labels()).containsEntry("container", "worker");
		assertThat(result.groups().get(1).fireCount()).isEqualTo(1);

		var occurrences = this.aggregations.occurrences(result.query(), api.labels());
		assertThat(occurrences).hasSize(6);
	}

	@Test
	void stickyAlertWaitsForManualResolve() throws Exception {
		createRule("Disk alerts", "alertname", MatchOp.EQUAL, "DiskFailure", true);
		Map<String, String> disk = Map.of("alertname", "DiskFailure", "instance", "node-1");
		Instant startsAt = Instant.now().minus(Duration.ofMinutes(5));

		send("firing", disk, startsAt);
		send("resolved", disk, startsAt);

		AlertOccurrence awaiting = this.alerts.findByState(AlertState.AWAITING_MANUAL_RESOLVE, 10).getFirst();
		assertThat(awaiting.alertname()).isEqualTo("DiskFailure");
		assertThat(awaiting.sticky()).isTrue();
		assertThat(awaiting.ruleName()).isEqualTo("Disk alerts");
		assertThat(awaiting.resolvedUpstreamAt()).isNotNull();

		// another resolved notification must not change anything
		send("resolved", disk, startsAt);
		assertThat(this.alerts.findById(awaiting.id()).orElseThrow().state())
			.isEqualTo(AlertState.AWAITING_MANUAL_RESOLVE);

		assertThat(this.resolveService.resolve(awaiting.id(), "operator", "Disk replaced")).isTrue();
		assertThat(this.resolveService.resolve(awaiting.id(), "operator", "again")).isFalse();

		AlertOccurrence resolved = this.alerts.findById(awaiting.id()).orElseThrow();
		assertThat(resolved.state()).isEqualTo(AlertState.MANUALLY_RESOLVED);
		assertThat(resolved.resolvedBy()).isEqualTo("operator");
		assertThat(resolved.resolveComment()).isEqualTo("Disk replaced");
		assertThat(this.alerts.findEvents(resolved.id())).extracting(AlertEvent::type)
			.contains(AlertEvent.Type.MANUAL_RESOLVE);
	}

	@Test
	void nonStickyAlertCannotBeResolvedManually() throws Exception {
		Instant startsAt = Instant.now().minus(Duration.ofMinutes(5));
		send("firing", CRASHLOOP, startsAt);
		AlertOccurrence firing = this.alerts.findByState(AlertState.FIRING, 10).getFirst();

		assertThat(firing.isManuallyResolvable()).isFalse();
		assertThat(this.resolveService.resolve(firing.id(), "operator", null)).isFalse();
	}

	@Test
	void resolvedWithoutPriorFiringCreatesOccurrence() throws Exception {
		createRule("Disk alerts", "alertname", MatchOp.EQUAL, "DiskFailure", true);
		send("resolved", Map.of("alertname", "DiskFailure", "instance", "node-2"),
				Instant.now().minus(Duration.ofHours(1)));

		assertThat(this.alerts.findByState(AlertState.AWAITING_MANUAL_RESOLVE, 10)).hasSize(1);
	}

	@Test
	void newRuleIsAppliedToExistingOccurrences() throws Exception {
		send("firing", CRASHLOOP, Instant.now().minus(Duration.ofMinutes(5)));
		assertThat(this.alerts.findByState(AlertState.FIRING, 10).getFirst().ruleId()).isNull();

		long ruleId = createRule("Crash loops", "alertname", MatchOp.REGEX, "KubePod.*", true);

		AlertOccurrence occurrence = this.alerts.findByState(AlertState.FIRING, 10).getFirst();
		assertThat(occurrence.ruleId()).isEqualTo(ruleId);
		assertThat(occurrence.sticky()).isTrue();
		var result = this.aggregations
			.aggregate(new AggregationQuery(RuleScope.rule(ruleId), TimeWindow.LAST_24H, List.of("namespace")));
		assertThat(result.groups()).singleElement().satisfies(g -> assertThat(g.fireCount()).isEqualTo(1));
	}

	private long createRule(String name, String label, MatchOp op, String value, boolean sticky) {
		RuleForm form = new RuleForm();
		form.setName(name);
		form.setSticky(sticky);
		form.setGroupBy("alertname, namespace");
		form.getMatchers().add(new MatcherRow(label, op.symbol(), value));
		return this.rules.create(form, "test");
	}

	private String fingerprintOf() {
		return this.jdbc.sql("select fingerprint from alert_occurrence limit 1").query(String.class).single();
	}

}
