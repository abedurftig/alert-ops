package dev.alertops.silence;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import dev.alertops.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SilenceIntegrationTest extends IntegrationTest {

	private static final String ICON = "class=\"silenced float-tip\"";

	private static final Map<String, String> MINE = Map.of("alertname", "alert-one", "cluster", "test", "namespace",
			"mine", "container", "app", "pod", "app-1");

	private static final Map<String, String> OTHER = Map.of("alertname", "alert-one", "cluster", "test", "namespace",
			"other", "container", "app", "pod", "app-2");

	@BeforeEach
	void sendAlerts() throws Exception {
		Instant startsAt = Instant.now().minus(Duration.ofMinutes(5));
		send("firing", MINE, startsAt);
		send("firing", OTHER, startsAt);
	}

	@Test
	void silenceFromGroupSilencesTheGroupUntilExpired() throws Exception {
		// the group page offers a pre-filled silence form
		this.mvc.perform(groupPage("mine").with(user("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("/silences/new?back=")))
			.andExpect(content().string(not(containsString("This group is silenced"))));
		this.mvc.perform(get("/silences/new").param("l.alertname", "alert-one")
			.param("l.namespace", "mine")
			.with(user("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("value=\"mine\"")));

		this.mvc.perform(createSilence("2h", "alertname", "alert-one", "cluster", "test", "namespace", "mine")
			.param("back", "/aggregations")
			.with(user("operator")))
			.andExpect(redirectedUrl("/aggregations"));

		// silence has three labels, the group four (container): still silenced; the other namespace is not
		String aggregations = this.mvc.perform(get("/aggregations").with(user("viewer")))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		assertThat(count(aggregations, ICON)).isEqualTo(1);
		assertThat(aggregations).contains("Silenced by\n#1 {alertname=&quot;alert-one&quot;");

		this.mvc.perform(groupPage("mine").with(user("viewer")))
			.andExpect(content().string(containsString("This group is silenced")));
		this.mvc.perform(groupPage("other").with(user("viewer")))
			.andExpect(content().string(not(containsString("This group is silenced"))));
		this.mvc.perform(get("/alerts/{id}", occurrenceId("mine")).with(user("viewer")))
			.andExpect(content().string(containsString("This alert is silenced")));
		this.mvc.perform(get("/alerts/{id}", occurrenceId("other")).with(user("viewer")))
			.andExpect(content().string(not(containsString("This alert is silenced"))));

		this.mvc.perform(post("/silences/{id}/expire", silenceId()).with(user("operator")).with(csrf()))
			.andExpect(redirectedUrl("/silences"));
		this.mvc.perform(get("/aggregations").with(user("viewer")))
			.andExpect(content().string(not(containsString(ICON))));
		this.mvc.perform(get("/silences").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("No active silences.")))
			.andExpect(content().string(containsString("expired by user")));
	}

	@Test
	void silenceOnLabelOutsideTheGroupSilencesOnlyMatchingAlerts() throws Exception {
		this.mvc.perform(createSilence("1h", "alertname", "alert-one", "pod", "app-1").with(user("operator")))
			.andExpect(redirectedUrl("/silences"));

		this.mvc.perform(get("/aggregations").with(user("viewer")))
			.andExpect(content().string(not(containsString(ICON))));
		this.mvc.perform(groupPage("mine").with(user("viewer")))
			.andExpect(content().string(not(containsString("This group is silenced"))))
			.andExpect(content().string(containsString(ICON)));
		this.mvc.perform(get("/alerts/{id}", occurrenceId("mine")).with(user("viewer")))
			.andExpect(content().string(containsString("This alert is silenced")));
	}

	@Test
	void viewerCannotCreateOrExpireSilences() throws Exception {
		this.mvc.perform(get("/silences").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(not(containsString("New silence"))));
		this.mvc.perform(get("/silences/new").with(user("viewer"))).andExpect(status().isForbidden());
		this.mvc.perform(createSilence("1h", "alertname", "alert-one").with(user("viewer")))
			.andExpect(status().isForbidden());
		this.mvc.perform(createSilence("1h", "alertname", "alert-one").with(user("operator")))
			.andExpect(status().is3xxRedirection());
		this.mvc.perform(post("/silences/{id}/expire", silenceId()).with(user("viewer")).with(csrf()))
			.andExpect(status().isForbidden());
	}

	@Test
	void invalidSilencesAreRejected() throws Exception {
		this.mvc.perform(createSilence("60d", "alertname", "alert-one").with(user("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("at most 30 days")));
		this.mvc.perform(createSilence("forever", "alertname", "alert-one").with(user("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Enter a duration")));
		this.mvc.perform(post("/silences").param("duration", "1h")
			.param("comment", "x")
			.param("matchers[0].label", "alertname")
			.param("matchers[0].op", "=~")
			.param("matchers[0].value", "(unclosed")
			.with(user("operator"))
			.with(csrf())).andExpect(status().isOk()).andExpect(content().string(containsString("invalid regex")));
		this.mvc.perform(post("/silences").param("duration", "1h").param("comment", "x").with(user("operator")).with(csrf()))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("At least one matcher is required")));
		// no comment
		this.mvc.perform(post("/silences").param("duration", "1h")
			.param("matchers[0].label", "alertname")
			.param("matchers[0].op", "=")
			.param("matchers[0].value", "alert-one")
			.with(user("operator"))
			.with(csrf())).andExpect(status().isOk());
		assertThat(silenceCount()).isZero();
	}

	@Test
	void scopedOperatorIsConfinedToTheirScope() throws Exception {
		// missing namespace matcher: would silence other namespaces too
		this.mvc.perform(createSilence("1h", "alertname", "alert-one", "cluster", "test").with(scoped("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Your access is restricted")));
		this.mvc.perform(createSilence("1h", "alertname", "alert-one", "cluster", "test", "namespace", "other")
			.with(scoped("operator"))).andExpect(status().isOk());
		assertThat(silenceCount()).isZero();

		this.mvc.perform(createSilence("1h", "alertname", "alert-one", "cluster", "test", "namespace", "mine")
			.with(scoped("operator"))).andExpect(redirectedUrl("/silences"));
		long own = silenceId();

		// a global silence by an unrestricted operator is neither listed nor expirable for the scoped user
		this.mvc.perform(createSilence("1h", "alertname", "global-alert").with(user("operator")))
			.andExpect(redirectedUrl("/silences"));
		long global = this.jdbc.sql("select max(id) from silence").query(Long.class).single();
		this.mvc.perform(get("/silences").with(scoped("viewer")))
			.andExpect(content().string(containsString("silence-" + own)))
			.andExpect(content().string(not(containsString("global-alert"))));
		this.mvc.perform(post("/silences/{id}/expire", global).with(scoped("operator")).with(csrf()))
			.andExpect(status().isNotFound());
		this.mvc.perform(post("/silences/{id}/expire", own).with(scoped("operator")).with(csrf()))
			.andExpect(redirectedUrl("/silences"));
	}

	@Test
	void operatorEditsActiveSilence() throws Exception {
		this.mvc.perform(createSilence("2h", "alertname", "alert-one", "cluster", "test", "namespace", "mine")
			.with(user("operator"))).andExpect(redirectedUrl("/silences"));
		long id = silenceId();
		Instant endsAt = silenceEnd(id);

		this.mvc.perform(get("/silences/{id}/edit", id).with(user("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Edit silence #" + id)))
			.andExpect(content().string(containsString("value=\"mine\"")))
			.andExpect(content().string(containsString("keep current end")));

		// widen to all namespaces, keep the end
		this.mvc.perform(post("/silences/{id}", id).param("duration", "")
			.param("comment", "whole cluster")
			.param("matchers[0].label", "alertname")
			.param("matchers[0].op", "=")
			.param("matchers[0].value", "alert-one")
			.param("matchers[1].label", "cluster")
			.param("matchers[1].op", "=")
			.param("matchers[1].value", "test")
			.with(user("operator"))
			.with(csrf())).andExpect(redirectedUrl("/silences"));
		assertThat(silenceCount()).isEqualTo(1);
		assertThat(silenceEnd(id)).isEqualTo(endsAt);
		String aggregations = this.mvc.perform(get("/aggregations").with(user("viewer")))
			.andReturn()
			.getResponse()
			.getContentAsString();
		assertThat(count(aggregations, ICON)).isEqualTo(2);
		this.mvc.perform(get("/silences").with(user("viewer")))
			.andExpect(content().string(containsString("edited by user")))
			.andExpect(content().string(containsString("whole cluster")));

		// a new duration counts from now
		this.mvc.perform(createSilenceUpdate(id, "4d", "alertname", "alert-one").with(user("operator")))
			.andExpect(redirectedUrl("/silences"));
		assertThat(Duration.between(Instant.now(), silenceEnd(id))).isBetween(Duration.ofDays(4).minusMinutes(1),
				Duration.ofDays(4));

		// validation applies as when creating
		this.mvc.perform(createSilenceUpdate(id, "60d", "alertname", "alert-one").with(user("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("at most 30 days")))
			.andExpect(content().string(containsString("Edit silence #" + id)));

		// ended silences cannot be edited
		this.mvc.perform(post("/silences/{id}/expire", id).with(user("operator")).with(csrf()));
		this.mvc.perform(get("/silences/{id}/edit", id).with(user("operator")))
			.andExpect(redirectedUrl("/silences"));
		this.mvc.perform(createSilenceUpdate(id, "1h", "alertname", "changed").with(user("operator")))
			.andExpect(redirectedUrl("/silences"));
		assertThat(this.jdbc.sql("select matchers::text from silence").query(String.class).single())
			.doesNotContain("changed");
	}

	@Test
	void editingIsLimitedByRoleAndScope() throws Exception {
		this.mvc.perform(createSilence("1h", "alertname", "alert-one", "cluster", "test", "namespace", "mine")
			.with(scoped("operator"))).andExpect(redirectedUrl("/silences"));
		long own = silenceId();
		this.mvc.perform(get("/silences/{id}/edit", own).with(user("viewer"))).andExpect(status().isForbidden());
		this.mvc.perform(createSilenceUpdate(own, "1h", "alertname", "x").with(user("viewer")))
			.andExpect(status().isForbidden());

		// a scoped operator cannot widen their silence beyond their scope
		this.mvc.perform(createSilenceUpdate(own, "", "alertname", "alert-one", "cluster", "test").with(scoped("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Your access is restricted")));

		this.mvc.perform(createSilence("1h", "alertname", "global-alert").with(user("operator")))
			.andExpect(redirectedUrl("/silences"));
		long global = this.jdbc.sql("select max(id) from silence").query(Long.class).single();
		this.mvc.perform(get("/silences/{id}/edit", global).with(scoped("operator"))).andExpect(status().isNotFound());
		this.mvc.perform(createSilenceUpdate(global, "", "alertname", "global-alert", "cluster", "test", "namespace",
				"mine").with(scoped("operator"))).andExpect(status().isNotFound());
	}

	private MockHttpServletRequestBuilder createSilenceUpdate(long id, String duration, String... labelValues) {
		MockHttpServletRequestBuilder request = post("/silences/{id}", id).param("duration", duration)
			.param("comment", "edited")
			.with(csrf());
		for (int i = 0; i < labelValues.length / 2; i++) {
			request.param("matchers[" + i + "].label", labelValues[2 * i])
				.param("matchers[" + i + "].op", "=")
				.param("matchers[" + i + "].value", labelValues[2 * i + 1]);
		}
		return request;
	}

	private Instant silenceEnd(long id) {
		return this.jdbc.sql("select ends_at from silence where id = :id")
			.param("id", id)
			.query(java.time.OffsetDateTime.class)
			.single()
			.toInstant();
	}

	private MockHttpServletRequestBuilder createSilence(String duration, String... labelValues) {
		MockHttpServletRequestBuilder request = post("/silences").param("duration", duration)
			.param("comment", "known issue")
			.with(csrf());
		for (int i = 0; i < labelValues.length / 2; i++) {
			request.param("matchers[" + i + "].label", labelValues[2 * i])
				.param("matchers[" + i + "].op", "=")
				.param("matchers[" + i + "].value", labelValues[2 * i + 1]);
		}
		return request;
	}

	private static MockHttpServletRequestBuilder groupPage(String namespace) {
		return get("/aggregations/group").param("rule", "all")
			.param("window", "24h")
			.param("groupBy", "alertname,cluster,namespace,container")
			.param("l.alertname", "alert-one")
			.param("l.cluster", "test")
			.param("l.namespace", namespace)
			.param("l.container", "app");
	}

	private long occurrenceId(String namespace) {
		return this.jdbc.sql("select id from alert_occurrence where labels ->> 'namespace' = :n")
			.param("n", namespace)
			.query(Long.class)
			.single();
	}

	private long silenceId() {
		return this.jdbc.sql("select id from silence").query(Long.class).single();
	}

	private long silenceCount() {
		return this.jdbc.sql("select count(*) from silence").query(Long.class).single();
	}

	private static int count(String text, String part) {
		return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
	}

	private static RequestPostProcessor user(String role) {
		return oidcLogin().idToken(t -> t.claim("preferred_username", role))
			.authorities(new SimpleGrantedAuthority("ROLE_" + role));
	}

	private static RequestPostProcessor scoped(String role) {
		return oidcLogin()
			.idToken(t -> t.claim("preferred_username", "scoped-" + role)
				.claim("clusters", List.of("test"))
				.claim("namespaces", List.of("mine")))
			.authorities(new SimpleGrantedAuthority("ROLE_" + role));
	}

}
