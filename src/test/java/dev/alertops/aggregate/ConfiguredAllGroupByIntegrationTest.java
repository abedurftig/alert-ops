package dev.alertops.aggregate;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import dev.alertops.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = "alertops.aggregations.all-group-by=alertname,service")
class ConfiguredAllGroupByIntegrationTest extends IntegrationTest {

	@Test
	void allAlertsAreGroupedByTheConfiguredLabels() throws Exception {
		send("firing", Map.of("alertname", "HighLatency", "service", "checkout", "container", "web"),
				Instant.now().minus(Duration.ofMinutes(3)));

		this.mvc
			.perform(get("/aggregations").param("rule", "all")
				.with(oidcLogin().idToken(t -> t.claim("preferred_username", "viewer"))
					.authorities(new SimpleGrantedAuthority("ROLE_viewer"))))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("value=\"alertname, service\"")))
			.andExpect(content().string(containsString("<th>service</th>")))
			.andExpect(content().string(not(containsString("<th>container</th>"))))
			.andExpect(content().string(containsString("checkout")));
	}

}
