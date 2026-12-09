package dev.alertops.notify;

import java.time.Instant;
import java.util.Map;

import dev.alertops.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

class NotificationRetryIntegrationTest extends IntegrationTest {

	@MockitoSpyBean
	private LoggingSender sender;

	@Autowired
	private NotificationDispatcher dispatcher;

	@Test
	void failedDeliveryIsRetriedWithBackoff() throws Exception {
		doThrow(new IllegalStateException("Teams unavailable")).when(this.sender).send(any(), any());
		this.mvc.perform(post("/notifications").param("name", "Disks")
			.param("enabled", "true")
			.param("teamsChannel", "ops")
			.param("matchers[0].label", "alertname")
			.param("matchers[0].op", "=")
			.param("matchers[0].value", "DiskFull")
			.with(oidcLogin().authorities(new SimpleGrantedAuthority("ROLE_operator")))
			.with(csrf())).andExpect(redirectedUrl("/notifications"));
		send("firing", Map.of("alertname", "DiskFull"), Instant.now().minusSeconds(60));
		this.dispatcher.dispatchDue();

		Map<String, Object> row = delivery();
		assertThat(row).containsEntry("status", "PENDING").containsEntry("attempts", 1)
			.containsEntry("error", "Teams unavailable");
		assertThat(((java.sql.Timestamp) row.get("next_attempt_at")).toInstant())
			.isAfter(Instant.now().plusSeconds(20));
		// not due yet
		this.dispatcher.dispatchDue();
		assertThat(delivery()).containsEntry("attempts", 1);

		doCallRealMethod().when(this.sender).send(any(), any());
		this.jdbc.sql("update notification_delivery set next_attempt_at = now() - interval '1 minute'").update();
		this.dispatcher.dispatchDue();
		assertThat(delivery()).containsEntry("status", "SENT").containsEntry("error", null);
	}

	@Test
	void deliveryFailsAfterMaxAttempts() throws Exception {
		doThrow(new IllegalStateException("down")).when(this.sender).send(any(), any());
		this.mvc.perform(post("/notifications").param("name", "Disks")
			.param("enabled", "true")
			.param("emailTo", "oncall@example.com")
			.param("matchers[0].label", "alertname")
			.param("matchers[0].op", "=")
			.param("matchers[0].value", "DiskFull")
			.with(oidcLogin().authorities(new SimpleGrantedAuthority("ROLE_operator")))
			.with(csrf())).andExpect(redirectedUrl("/notifications"));
		send("firing", Map.of("alertname", "DiskFull"), Instant.now().minusSeconds(60));
		for (int i = 0; i < 5; i++) {
			this.jdbc.sql("update notification_delivery set next_attempt_at = now() - interval '1 minute'").update();
			this.dispatcher.dispatchDue();
		}
		assertThat(delivery()).containsEntry("status", "FAILED").containsEntry("attempts", 5);
	}

	private Map<String, Object> delivery() {
		return this.jdbc.sql("select status, attempts, error, next_attempt_at from notification_delivery")
			.query()
			.singleRow();
	}

}
