package dev.alertops.web;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import dev.alertops.IntegrationTest;
import dev.alertops.matcher.Matcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Users with {@code clusters} / {@code namespaces} ID token claims only see alerts within them.
 */
class AccessScopeIntegrationTest extends IntegrationTest {

	private static final String IN_SCOPE = "InScopeAlert";

	private static final String OTHER_NAMESPACE = "OtherNamespaceAlert";

	private static final String OTHER_CLUSTER = "OtherClusterAlert";

	private static final String UNLABELLED = "UnlabelledAlert";

	@BeforeEach
	void sendAlerts() throws Exception {
		Instant startsAt = Instant.now().minus(Duration.ofMinutes(5));
		send("firing", Map.of("alertname", IN_SCOPE, "cluster", "k8s_test", "namespace", "ccg-eai"), startsAt);
		send("firing", Map.of("alertname", OTHER_NAMESPACE, "cluster", "k8s_test", "namespace", "payments"), startsAt);
		send("firing", Map.of("alertname", OTHER_CLUSTER, "cluster", "k8s_dev", "namespace", "ccg-eai"), startsAt);
		send("firing", Map.of("alertname", UNLABELLED), startsAt);
	}

	@Test
	void activePageShowsOnlyAlertsInScope() throws Exception {
		this.mvc.perform(get("/").with(scoped("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString(IN_SCOPE)))
			.andExpect(content().string(onlyInScope()))
			.andExpect(content().string(containsString(">restricted access</span>")))
			.andExpect(content().string(containsString("data-tooltip=\"Clusters: k8s_prod, k8s_test\nNamespaces: ccg-eai\"")))
			.andExpect(content().string(not(containsString("<option value=\"k8s_dev\">"))))
			.andExpect(content().string(not(containsString("<option value=\"payments\">"))));
		// the user cannot widen the scope with the filter
		this.mvc.perform(get("/").param("cluster", "k8s_dev").with(scoped("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(not(containsString(OTHER_CLUSTER))));
	}

	@Test
	void aggregationsShowOnlyAlertsInScope() throws Exception {
		this.mvc.perform(get("/aggregations").with(scoped("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString(IN_SCOPE)))
			.andExpect(content().string(onlyInScope()));
		this.mvc
			.perform(get("/aggregations/group").param("rule", "all")
				.param("groupBy", "alertname")
				.param("l.alertname", OTHER_NAMESPACE)
				.with(scoped("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(not(containsString("/alerts/"))));
	}

	@Test
	void alertsOutOfScopeAreNotFound() throws Exception {
		long inScope = occurrenceId(IN_SCOPE);
		long outOfScope = occurrenceId(OTHER_NAMESPACE);
		this.mvc.perform(get("/alerts/{id}", inScope).with(scoped("viewer"))).andExpect(status().isOk());
		this.mvc.perform(get("/alerts/{id}", outOfScope).with(scoped("viewer"))).andExpect(status().isNotFound());
		this.mvc.perform(get("/alerts/{id}", occurrenceId(UNLABELLED)).with(scoped("viewer")))
			.andExpect(status().isNotFound());
		this.mvc.perform(post("/alerts/{id}/resolve", outOfScope).with(scoped("operator")).with(csrf()))
			.andExpect(status().isNotFound());
	}

	@Test
	void eventsPageHidesPayloadsWithAlertsOutOfScope() throws Exception {
		this.mvc.perform(get("/events").with(scoped("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString(IN_SCOPE)))
			.andExpect(content().string(onlyInScope()));
		this.mvc.perform(get("/events/{id}/payload", inputEventId(IN_SCOPE)).with(scoped("viewer")))
			.andExpect(status().isOk());
		this.mvc.perform(get("/events/{id}/payload", inputEventId(OTHER_CLUSTER)).with(scoped("viewer")))
			.andExpect(status().isNotFound());
	}

	@Test
	void rulePreviewCountsOnlyAlertsInScope() throws Exception {
		this.mvc
			.perform(post("/rules/preview").param("name", "all")
				.param("priority", "10")
				.param("groupBy", "alertname")
				.param("matchers[0].label", "alertname")
				.param("matchers[0].op", "=~")
				.param("matchers[0].value", ".*")
				.with(scoped("admin"))
				.with(csrf()))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("<strong>1</strong> of <span>1</span>")));
	}

	@Test
	void userWithoutClaimsSeesEverything() throws Exception {
		this.mvc
			.perform(get("/").with(oidcLogin().idToken(t -> t.claim("preferred_username", "viewer"))
				.authorities(new SimpleGrantedAuthority("ROLE_viewer"))))
			.andExpect(status().isOk())
			.andExpect(content().string(allOf(containsString(IN_SCOPE), containsString(OTHER_NAMESPACE),
					containsString(OTHER_CLUSTER), containsString(UNLABELLED))));
	}

	private static org.hamcrest.Matcher<String> onlyInScope() {
		return allOf(not(containsString(OTHER_NAMESPACE)), not(containsString(OTHER_CLUSTER)),
				not(containsString(UNLABELLED)));
	}

	private long occurrenceId(String alertname) {
		return this.jdbc.sql("select id from alert_occurrence where alertname = :n")
			.param("n", alertname)
			.query(Long.class)
			.single();
	}

	private long inputEventId(String alertname) {
		return this.jdbc.sql("select id from input_event where payload::text like :p")
			.param("p", "%" + alertname + "%")
			.query(Long.class)
			.single();
	}

	private static RequestPostProcessor scoped(String role) {
		return oidcLogin()
			.idToken(t -> t.claim("preferred_username", "scoped-" + role)
				.claim("clusters", List.of("k8s_test", "k8s_prod"))
				.claim("namespaces", List.of("ccg-eai")))
			.authorities(new SimpleGrantedAuthority("ROLE_" + role));
	}

}
