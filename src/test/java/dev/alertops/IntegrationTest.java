package dev.alertops;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import dev.alertops.notify.NotificationMatcher;
import dev.alertops.rule.RuleMatcher;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base class for tests against a real PostgreSQL (Testcontainers) with the full
 * application context. The database is cleaned before each test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class IntegrationTest {

	protected static final String WEBHOOK = "/api/v1/alertmanager/webhook";

	@Autowired
	protected MockMvc mvc;

	@Autowired
	protected JdbcClient jdbc;

	@Autowired
	protected JsonMapper jsonMapper;

	@Autowired
	private RuleMatcher ruleMatcher;

	@Autowired
	private NotificationMatcher notificationMatcher;

	@BeforeEach
	void cleanDatabase() {
		this.jdbc.sql("truncate notification_delivery, notification, alert_event, alert_occurrence, input_event, handling_rule, silence restart identity cascade")
			.update();
		this.ruleMatcher.invalidate();
		this.notificationMatcher.invalidate();
	}

	protected ResultActions postWebhook(String json) throws Exception {
		return this.mvc.perform(post(WEBHOOK).contentType(MediaType.APPLICATION_JSON)
			.content(json)
			.with(jwt().jwt(j -> j.claim("azp", "alertmanager"))
				.authorities(new SimpleGrantedAuthority("ROLE_alert-ingest"))));
	}

	protected void send(String status, Map<String, String> labels, Instant startsAt) throws Exception {
		postWebhook(payload(status, labels, startsAt)).andExpect(status().isOk());
	}

	/** A non-grouped Alertmanager notification carrying a single alert. */
	protected String payload(String status, Map<String, String> labels, Instant startsAt) {
		String fingerprint = Integer.toHexString(
				labels.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList().toString().hashCode());
		Instant endsAt = "resolved".equals(status) ? startsAt.plusSeconds(300) : Instant.parse("0001-01-01T00:00:00Z");
		Map<String, Object> alert = Map.of("status", status, "labels", labels, "annotations",
				Map.of("summary", "Test alert " + labels.get("alertname")), "startsAt", startsAt.toString(), "endsAt",
				endsAt.toString(), "generatorURL", "http://prometheus/graph", "fingerprint", fingerprint);
		Map<String, Object> payload = Map.of("version", "4", "status", status, "receiver", "alert-ops", "groupKey",
				labels.entrySet()
					.stream()
					.map(e -> e.getKey() + "=" + e.getValue())
					.collect(Collectors.joining(",", "{}:{", "}")),
				"groupLabels", labels, "commonLabels", labels, "commonAnnotations", Map.of(), "externalURL",
				"http://alertmanager", "alerts", List.of(alert));
		return this.jsonMapper.writeValueAsString(payload);
	}

}
