package dev.alertops.notify;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.alertops.IntegrationTest;
import dev.alertops.alert.AccessScope;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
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

class NotificationIntegrationTest extends IntegrationTest {

	private static final Map<String, String> MINE = Map.of("alertname", "DiskFull", "cluster", "test", "namespace",
			"mine", "container", "app");

	private static final Map<String, String> OTHER = Map.of("alertname", "DiskFull", "cluster", "test", "namespace",
			"other", "container", "app");

	@Autowired
	private NotificationDispatcher dispatcher;

	@Autowired
	private RepeatJob repeatJob;

	@Autowired
	private DeliveryRepository deliveries;

	@Test
	void newFiringAlertIsSentRightAwayToEveryOutputOnce() throws Exception {
		createNotification(notification("Disks", "emailTo", "oncall@example.com, team@example.com", "teamsChannel", "ops-alerts"));
		Instant startsAt = Instant.now().minus(Duration.ofMinutes(2));
		send("firing", MINE, startsAt);
		send("firing", OTHER, startsAt);

		// sent by the after-commit wake-up, without waiting for the poller
		awaitNoPending();
		assertThat(statuses("mine")).containsExactly("FIRING:SENT", "FIRING:SENT");
		assertThat(statuses("other")).isEmpty();

		// a repeated webhook call changes nothing
		send("firing", MINE, startsAt);
		this.dispatcher.dispatchDue();
		assertThat(statuses("mine")).hasSize(2);

		this.mvc.perform(get("/notifications").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Disks")))
			.andExpect(content().string(containsString("Email: oncall@example.com, team@example.com")))
			.andExpect(content().string(containsString("delivery-sent")));
		this.mvc.perform(get("/alerts/{id}", occurrenceId("mine")).with(user("viewer")))
			.andExpect(content().string(containsString("<h2>Notifications</h2>")));
	}

	@Test
	void silencedAlertsAndDisabledNotificationsAreSkipped() throws Exception {
		createNotification(notification("Disks"));
		this.mvc.perform(post("/silences").param("duration", "1h")
			.param("comment", "maintenance")
			.param("matchers[0].label", "namespace")
			.param("matchers[0].op", "=")
			.param("matchers[0].value", "mine")
			.with(user("operator"))
			.with(csrf())).andExpect(status().is3xxRedirection());
		send("firing", MINE, Instant.now().minusSeconds(60));
		this.dispatcher.dispatchDue();
		assertThat(statuses("mine")).containsExactly("FIRING:SKIPPED_SILENCED");

		// disabled between queueing and sending
		long id = notificationId("Disks");
		this.deliveries.insert(id, occurrenceId("mine"), DeliveryKind.REPEAT, 0,
				new NotificationOutput(NotificationOutput.Type.TEAMS, "ops"), null, null, Instant.now());
		this.mvc.perform(post("/notifications/{id}/enabled", id).param("enabled", "false")
			.with(user("operator"))
			.with(csrf())).andExpect(redirectedUrl("/notifications"));
		this.dispatcher.dispatchDue();
		assertThat(statuses("mine")).containsExactly("FIRING:SKIPPED_SILENCED", "REPEAT:SKIPPED_DISABLED");

		// a disabled notification queues nothing for new alerts
		send("firing", OTHER, Instant.now().minusSeconds(60));
		assertThat(statuses("other")).isEmpty();
	}

	@Test
	void resolvedIsSentOnlyWhenConfiguredAndAfterTheManualResolveOfStickyAlerts() throws Exception {
		createNotification(notification("With resolved", "notifyResolved", "true"));
		createNotification(notification("Without resolved"));
		createNotification(notification("Sticky", "matchers[0].value", "other", "notifyResolved", "true"));
		Instant startsAt = Instant.now().minus(Duration.ofMinutes(5));
		send("firing", MINE, startsAt);
		send("resolved", MINE, startsAt);
		this.dispatcher.dispatchDue();
		assertThat(statusesOf("With resolved")).containsExactly("FIRING:SENT", "RESOLVED:SENT");
		assertThat(statusesOf("Without resolved")).containsExactly("FIRING:SENT");

		// sticky rule: the upstream resolve only makes it await a manual resolve
		this.mvc.perform(post("/rules").with(user("admin"))
			.with(csrf())
			.param("name", "Sticky disks")
			.param("priority", "10")
			.param("groupBy", "alertname")
			.param("sticky", "true")
			.param("enabled", "true")
			.param("matchers[0].label", "namespace")
			.param("matchers[0].op", "=")
			.param("matchers[0].value", "other")).andExpect(status().isOk());
		send("firing", OTHER, startsAt);
		send("resolved", OTHER, startsAt);
		this.dispatcher.dispatchDue();
		assertThat(statuses("other")).containsExactly("FIRING:SENT");
		this.mvc.perform(post("/alerts/{id}/resolve", occurrenceId("other")).with(user("operator")).with(csrf()))
			.andExpect(status().is3xxRedirection());
		this.dispatcher.dispatchDue();
		assertThat(statuses("other")).containsExactly("FIRING:SENT", "RESOLVED:SENT");
	}

	@Test
	void openAlertsAreRepeatedAfterTheInterval() throws Exception {
		createNotification(notification("Repeat", "repeatInterval", "30m"));
		Instant startsAt = Instant.now().minus(Duration.ofHours(1));
		send("firing", MINE, startsAt);
		this.dispatcher.dispatchDue();
		assertThat(this.repeatJob.run()).isZero();

		this.jdbc.sql("update notification_delivery set created_at = created_at - interval '31 minutes'").update();
		assertThat(this.repeatJob.run()).isEqualTo(1);
		assertThat(this.repeatJob.run()).isZero();
		this.dispatcher.dispatchDue();
		assertThat(statuses("mine")).containsExactly("FIRING:SENT", "REPEAT:SENT");

		// no repeats once resolved
		send("resolved", MINE, startsAt);
		this.jdbc.sql("update notification_delivery set created_at = created_at - interval '31 minutes'").update();
		assertThat(this.repeatJob.run()).isZero();
	}

	@Test
	void flappingGroupIsNotifiedOnceWhenTheThresholdIsReached() throws Exception {
		createNotification(notification("Flapping", "flapCount", "3", "flapWindow", "1h"));
		Instant base = Instant.now().minus(Duration.ofMinutes(50));
		// default rule: grouped by alertname, so both namespaces count for the same group
		send("firing", MINE, base);
		send("resolved", MINE, base);
		send("firing", OTHER, base.plus(Duration.ofMinutes(10)));
		this.dispatcher.dispatchDue();
		assertThat(statusesOf("Flapping")).isEmpty();

		send("firing", MINE, base.plus(Duration.ofMinutes(20)));
		this.dispatcher.dispatchDue();
		assertThat(statusesOf("Flapping")).containsExactly("FLAPPING:SENT");
		assertThat(this.jdbc.sql("select detail from notification_delivery").query(String.class).single())
			.isEqualTo("Fired 3 times in the last 1h");

		send("firing", MINE, base.plus(Duration.ofMinutes(30)));
		this.dispatcher.dispatchDue();
		assertThat(statusesOf("Flapping")).containsExactly("FLAPPING:SENT");
	}

	@Test
	void operatorsManageNotificationsWithValidation() throws Exception {
		this.mvc.perform(get("/notifications").with(user("viewer")))
			.andExpect(status().isOk())
			.andExpect(content().string(not(containsString("New notification"))));
		this.mvc.perform(get("/notifications/new").with(user("viewer"))).andExpect(status().isForbidden());
		this.mvc.perform(notification("x").with(user("viewer"))).andExpect(status().isForbidden());

		this.mvc.perform(get("/notifications/new").param("l.alertname", "DiskFull")
			.param("l.namespace", "mine")
			.param("back", "/aggregations")
			.with(user("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("value=\"mine\"")))
			.andExpect(content().string(containsString("value=\"DiskFull\"")));

		this.mvc.perform(notification("No outputs", "teamsChannel", "").with(user("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Enter email recipients, a Teams channel or both")));
		this.mvc.perform(notification("Bad email", "emailTo", "not-an-address").with(user("operator")))
			.andExpect(content().string(containsString("Not an email address: not-an-address")));
		this.mvc.perform(notification("Half flap", "flapCount", "3").with(user("operator")))
			.andExpect(content().string(containsString("Enter a time window")));
		this.mvc.perform(notification("Fast repeat", "repeatInterval", "1m").with(user("operator")))
			.andExpect(content().string(containsString("Repeat at most every 5 minutes")));
		assertThat(this.jdbc.sql("select count(*) from notification").query(Long.class).single()).isZero();

		createNotification(notification("Disks"));
		this.mvc.perform(notification("Disks").with(user("operator")))
			.andExpect(content().string(containsString("already exists")));
		long id = notificationId("Disks");
		this.mvc.perform(get("/notifications/{id}/edit", id).with(user("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Edit notification: Disks")));
		this.mvc.perform(post("/notifications/{id}", id).param("name", "Disks renamed")
			.param("enabled", "true")
			.param("teamsChannel", "ops")
			.param("repeatInterval", "2h")
			.param("matchers[0].label", "namespace")
			.param("matchers[0].op", "=")
			.param("matchers[0].value", "mine")
			.with(user("operator"))
			.with(csrf())).andExpect(redirectedUrl("/notifications"));
		this.mvc.perform(get("/notifications").with(user("viewer")))
			.andExpect(content().string(containsString("every firing · repeat every 2h")));
		this.mvc.perform(post("/notifications/{id}/delete", id).with(user("operator")).with(csrf()))
			.andExpect(redirectedUrl("/notifications"));
		assertThat(this.jdbc.sql("select count(*) from notification").query(Long.class).single()).isZero();
	}

	@Test
	void scopedOperatorIsConfinedToTheirScope() throws Exception {
		this.mvc.perform(notification("Too wide").with(scoped("operator")))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("Your access is restricted")));
		this.mvc.perform(notification("Mine", "matchers[1].label", "cluster", "matchers[1].op", "=", "matchers[1].value", "test")
			.with(scoped("operator"))).andExpect(redirectedUrl("/notifications"));

		createNotification(notification("Global", "matchers[0].label", "alertname", "matchers[0].value", "DiskFull"));
		long global = notificationId("Global");
		this.mvc.perform(get("/notifications").with(scoped("viewer")))
			.andExpect(content().string(containsString("Mine")))
			.andExpect(content().string(not(containsString("Global"))));
		this.mvc.perform(get("/notifications/{id}/edit", global).with(scoped("operator")))
			.andExpect(status().isNotFound());
		this.mvc.perform(post("/notifications/{id}/delete", global).with(scoped("operator")).with(csrf()))
			.andExpect(status().isNotFound());
	}

	@Test
	void recentDeliveriesAreTheLatestWithinTheScope() throws Exception {
		Instant now = Instant.now();
		send("firing", MINE, now.minusSeconds(60));
		send("firing", OTHER, now.minusSeconds(60));
		createNotification(notification("Global", "matchers[0].label", "alertname", "matchers[0].value", "DiskFull"));
		long notification = notificationId("Global");
		NotificationOutput output = new NotificationOutput(NotificationOutput.Type.TEAMS, "ops-alerts");
		// Older deliveries for "mine", then more than a page of newer ones for "other".
		for (int i = 0; i < 3; i++) {
			this.deliveries.insert(notification, occurrenceId("mine"), DeliveryKind.REPEAT, 0, output, null, null, now);
		}
		for (int i = 0; i < 60; i++) {
			this.deliveries.insert(notification, occurrenceId("other"), DeliveryKind.REPEAT, 0, output, null, null, now);
		}

		List<Delivery> all = this.deliveries.findRecent(AccessScope.UNRESTRICTED, 50);
		assertThat(all).hasSize(50);
		assertThat(all).extracting(Delivery::id).isSortedAccordingTo(Comparator.reverseOrder());
		assertThat(this.deliveries.findRecent(new AccessScope(Set.of("test"), Set.of("mine")), 50)).hasSize(3)
			.allSatisfy(d -> assertThat(d.labels()).containsEntry("namespace", "mine"));
	}

	@Test
	void groupPageOffersANotificationForTheGroup() throws Exception {
		send("firing", MINE, Instant.now().minusSeconds(60));
		this.mvc.perform(get("/aggregations/group").param("rule", "all")
			.param("groupBy", "alertname,namespace")
			.param("l.alertname", "DiskFull")
			.param("l.namespace", "mine")
			.with(user("operator")))
			.andExpect(content().string(containsString("/notifications/new?back=")))
			.andExpect(content().string(containsString("l.namespace=mine")));
	}

	/**
	 * A notification for {@code namespace=mine} to a Teams channel. Overrides are name/value
	 * pairs that replace (or, for new names, add) parameters; an empty value clears one.
	 */
	private static MockHttpServletRequestBuilder notification(String name, String... overrides) {
		Map<String, String> params = new java.util.LinkedHashMap<>();
		params.put("name", name);
		params.put("enabled", "true");
		params.put("teamsChannel", "ops-alerts");
		params.put("matchers[0].label", "namespace");
		params.put("matchers[0].op", "=");
		params.put("matchers[0].value", "mine");
		for (int i = 0; i < overrides.length; i += 2) {
			params.put(overrides[i], overrides[i + 1]);
		}
		MockHttpServletRequestBuilder request = post("/notifications").with(csrf());
		params.forEach(request::param);
		return request;
	}

	private void createNotification(MockHttpServletRequestBuilder request) throws Exception {
		this.mvc.perform(request.with(user("operator"))).andExpect(redirectedUrl("/notifications"));
	}

	private void awaitNoPending() throws InterruptedException {
		long deadline = System.currentTimeMillis() + 5000;
		while (System.currentTimeMillis() < deadline) {
			long pending = this.jdbc.sql("select count(*) from notification_delivery where status = 'PENDING'")
				.query(Long.class)
				.single();
			long total = this.jdbc.sql("select count(*) from notification_delivery").query(Long.class).single();
			if (total > 0 && pending == 0) {
				return;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("Deliveries were not sent in time");
	}

	private List<String> statuses(String namespace) {
		return this.jdbc.sql("""
				select d.kind || ':' || d.status from notification_delivery d
				  join alert_occurrence o on o.id = d.occurrence_id
				 where o.labels ->> 'namespace' = :ns order by d.id
				""").param("ns", namespace).query(String.class).list();
	}

	private List<String> statusesOf(String notificationName) {
		return this.jdbc.sql("""
				select d.kind || ':' || d.status from notification_delivery d
				  join notification n on n.id = d.notification_id
				 where n.name = :name order by d.id
				""").param("name", notificationName).query(String.class).list();
	}

	private long occurrenceId(String namespace) {
		return this.jdbc.sql("select id from alert_occurrence where labels ->> 'namespace' = :ns order by id desc limit 1")
			.param("ns", namespace)
			.query(Long.class)
			.single();
	}

	private long notificationId(String name) {
		return this.jdbc.sql("select id from notification where name = :name")
			.param("name", name)
			.query(Long.class)
			.single();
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
