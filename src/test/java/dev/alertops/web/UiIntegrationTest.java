package dev.alertops.web;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import dev.alertops.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class  UiIntegrationTest extends IntegrationTest {

	private static final Map<String, String> DISK = Map.of("alertname", "DiskFailure", "instance", "node-1",
			"namespace", "storage", "severity", "critical");

	@Test
	void unauthenticatedBrowserIsRedirectedToLogin() throws Exception {
		this.mvc.perform(get("/").accept(MediaType.TEXT_HTML))
			.andExpect(status().is3xxRedirection())
			.andExpect(header().string("Location", containsString("/oauth2/authorization/keycloak")));
	}

	@Test
	void unauthenticatedHtmxRequestGets401() throws Exception {
		this.mvc.perform(get("/").header("HX-Request", "true")).andExpect(status().isUnauthorized());
	}

	@Test
	void htmxRequestIsNotReplayedAfterLogin() throws Exception {
		// A poll that hit an expired session must not become the saved request: the redirect
		// back after login (/?continue) would replay its HX-Request header and get an empty 401.
		MockHttpSession session = new MockHttpSession();
		this.mvc.perform(get("/").header("HX-Request", "true").accept(MediaType.TEXT_HTML).session(session))
			.andExpect(status().isUnauthorized());
		this.mvc.perform(get("/?continue").accept(MediaType.TEXT_HTML).session(session))
			.andExpect(status().is3xxRedirection())
			.andExpect(header().string("Location", containsString("/oauth2/authorization/keycloak")));
	}

	@Test
	void healthIsPublic() throws Exception {
		this.mvc.perform(get("/actuator/health")).andExpect(status().isOk());
	}

	@Test
	void viewerCanBrowseAllPages() throws Exception {
		Instant startsAt = Instant.now().minus(Duration.ofMinutes(3));
		send("firing", DISK, startsAt);
		long id = this.jdbc.sql("select id from alert_occurrence").query(Long.class).single();

		this.mvc.perform(get("/").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("DiskFailure")));
		this.mvc.perform(get("/").header("HX-Request", "true").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("id=\"active\"")));
		this.mvc.perform(get("/aggregations").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("DiskFailure")));
		this.mvc
			.perform(get("/aggregations").param("window", "7d")
				.param("groupBy", "alertname,instance")
				.header("HX-Request", "true")
				.with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("node-1")));
		this.mvc
			.perform(get("/aggregations/group").param("rule", "all")
				.param("window", "24h")
				.param("groupBy", "alertname,instance")
				.param("l.alertname", "DiskFailure")
				.param("l.instance", "node-1")
				.with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Firing episodes")));
		this.mvc.perform(get("/alerts/{id}", id).with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Timeline")));
		this.mvc.perform(get("/rules").with(user("viewer"))).andExpect(status().isOk());
		this.mvc.perform(get("/events").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("DiskFailure")));
		long inputEventId = this.jdbc.sql("select id from input_event").query(Long.class).single();
		this.mvc.perform(get("/events/{id}/payload", inputEventId).with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("alertname")));
	}

	@Test
	void activeAndAggregationPagesFilterByLabels() throws Exception {
		Instant startsAt = Instant.now().minus(Duration.ofMinutes(3));
		send("firing", Map.of("alertname", "EuOnlyAlert", "cluster", "prod-eu", "namespace", "payments"), startsAt);
		send("firing", Map.of("alertname", "UsOnlyAlert", "cluster", "prod-us", "namespace", "checkout"), startsAt);

		// dropdowns offer the seen values
		this.mvc.perform(get("/").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("<option value=\"prod-eu\">prod-eu</option>")))
			.andExpect(content().string(containsString("<option value=\"checkout\">checkout</option>")));

		this.mvc.perform(get("/").param("cluster", "prod-eu").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("EuOnlyAlert")))
			.andExpect(content().string(not(containsString("UsOnlyAlert"))));
		this.mvc
			.perform(get("/").param("filter", "alertname=~\"Us.*\"").header("HX-Request", "true").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("UsOnlyAlert")))
			.andExpect(content().string(not(containsString("EuOnlyAlert"))));

		this.mvc.perform(get("/aggregations").param("namespace", "checkout").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("UsOnlyAlert")))
			.andExpect(content().string(not(containsString("EuOnlyAlert"))))
			.andExpect(content().string(containsString("namespace=checkout")));

		// invalid matchers are reported, the page still renders
		this.mvc.perform(get("/aggregations").param("filter", "pod=~\"(\"").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Invalid regular expression")));
	}

	@Test
	void viewerCannotEditRulesOrResolve() throws Exception {
		this.mvc.perform(get("/rules/new").with(user("viewer"))).andExpect(status().isForbidden());
		this.mvc.perform(post("/rules").with(user("viewer")).with(csrf()).param("name", "x"))
			.andExpect(status().isForbidden());
		this.mvc.perform(post("/alerts/1/resolve").with(user("viewer")).with(csrf()))
			.andExpect(status().isForbidden());
	}

	@Test
	void adminManagesRulesAndOperatorResolves() throws Exception {
		this.mvc.perform(get("/rules/new").with(user("admin")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("New rule")));
		this.mvc.perform(get("/rules/matcher-row").param("index", "3").with(user("admin")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("matchers[3].label")));

		// validation errors re-render the editor
		this.mvc
			.perform(post("/rules").with(user("admin"))
				.with(csrf())
				.param("name", "Broken")
				.param("priority", "10")
				.param("groupBy", "alertname")
				.param("matchers[0].label", "alertname")
				.param("matchers[0].op", "=~")
				.param("matchers[0].value", "(unclosed"))
			.andExpect(status().isOk())
			.andExpect(header().doesNotExist("HX-Redirect"))
			.andExpect(content().string(containsString("invalid regex")));

		this.mvc
			.perform(post("/rules/preview").with(user("admin"))
				.with(csrf())
				.param("groupBy", "alertname")
				.param("matchers[0].label", "alertname")
				.param("matchers[0].op", "=")
				.param("matchers[0].value", "DiskFailure"))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Matches")));

		this.mvc
			.perform(post("/rules").with(user("admin"))
				.with(csrf())
				.param("name", "Disks")
				.param("priority", "10")
				.param("groupBy", "alertname, instance")
				.param("sticky", "true")
				.param("_sticky", "on")
				.param("enabled", "true")
				.param("_enabled", "on")
				// gap in indices: row 0 was removed in the browser
				.param("matchers[1].label", "alertname")
				.param("matchers[1].op", "=")
				.param("matchers[1].value", "DiskFailure"))
			.andExpect(status().isOk())
			.andExpect(header().string("HX-Redirect", "/rules"));
		long ruleId = this.jdbc.sql("select id from handling_rule where name = 'Disks'").query(Long.class).single();
		this.mvc.perform(get("/rules/{id}/edit", ruleId).with(user("admin")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("DiskFailure")));

		Instant startsAt = Instant.now().minus(Duration.ofMinutes(3));
		send("firing", DISK, startsAt);
		send("resolved", DISK, startsAt);
		long id = this.jdbc.sql("select id from alert_occurrence").query(Long.class).single();

		this.mvc.perform(get("/").with(user("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Resolve")));
		this.mvc
			.perform(post("/alerts/{id}/resolve", id).header("HX-Request", "true")
				.param("comment", "replaced disk")
				.with(user("operator"))
				.with(csrf()))
			.andExpect(status().isOk())
			.andExpect(header().string("HX-Trigger", "{\"alert-resolved\": {\"target\": \"body\"}}"));
		String state = this.jdbc.sql("select state from alert_occurrence where id = :id")
			.param("id", id)
			.query(String.class)
			.single();
		org.assertj.core.api.Assertions.assertThat(state).isEqualTo("MANUALLY_RESOLVED");

		this.mvc.perform(delete("/rules/{id}", ruleId).with(user("admin")).with(csrf()))
			.andExpect(status().isOk())
			.andExpect(header().string("HX-Redirect", "/rules"));
	}

	@Test
	void operatorCanResolveWholeGroup() throws Exception {
		this.mvc
			.perform(post("/rules").with(user("admin"))
				.with(csrf())
				.param("name", "Disks")
				.param("priority", "10")
				.param("groupBy", "alertname")
				.param("sticky", "true")
				.param("enabled", "true")
				.param("matchers[0].label", "alertname")
				.param("matchers[0].op", "=")
				.param("matchers[0].value", "DiskFailure"))
			.andExpect(header().exists("HX-Redirect"));
		Instant base = Instant.now().minus(Duration.ofHours(2));
		for (int i = 0; i < 3; i++) {
			send("firing", DISK, base.plus(Duration.ofMinutes(i * 10L)));
			send("resolved", DISK, base.plus(Duration.ofMinutes(i * 10L)));
		}

		this.mvc
			.perform(post("/aggregations/group/resolve").param("rule", "all")
				.param("window", "24h")
				.param("groupBy", "alertname")
				.param("l.alertname", "DiskFailure")
				.param("comment", "bulk")
				.with(user("operator"))
				.with(csrf()))
			.andExpect(status().is3xxRedirection());

		long open = this.jdbc.sql("select count(*) from alert_occurrence where state = 'AWAITING_MANUAL_RESOLVE'")
			.query(Long.class)
			.single();
		org.assertj.core.api.Assertions.assertThat(open).isZero();
	}

	private static RequestPostProcessor user(String role) {
		return oidcLogin().idToken(t -> t.claim("preferred_username", role))
			.authorities(new SimpleGrantedAuthority("ROLE_" + role));
	}

}
