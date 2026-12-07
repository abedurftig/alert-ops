package dev.alertops.ingest;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AlertmanagerPayloadTest {

	private final JsonMapper mapper = JsonMapper.builder().build();

	@Test
	void deserializesAlertmanagerWebhookPayload() throws IOException {
		AlertmanagerPayload payload;
		try (InputStream in = getClass().getResourceAsStream("/payloads/firing.json")) {
			payload = this.mapper.readValue(in, AlertmanagerPayload.class);
		}

		assertThat(payload.version()).isEqualTo("4");
		assertThat(payload.receiver()).isEqualTo("alert-ops");
		assertThat(payload.alerts()).hasSize(1);
		AlertmanagerAlert alert = payload.alerts().getFirst();
		assertThat(alert.isResolved()).isFalse();
		assertThat(alert.alertname()).isEqualTo("KubePodCrashLooping");
		assertThat(alert.labels()).containsEntry("namespace", "payments").containsEntry("container", "api");
		assertThat(alert.annotations()).containsEntry("summary", "Pod is crash looping.");
		assertThat(alert.startsAt()).isEqualTo(Instant.parse("2026-12-07T10:15:30.123Z"));
		assertThat(alert.effectiveEndsAt()).as("zero time means 'not ended'").isNull();
		assertThat(alert.effectiveFingerprint()).isEqualTo("6b2c4f0d8e1a7c39");
	}

	@Test
	void computesStableFingerprintWhenMissing() {
		AlertmanagerAlert a = new AlertmanagerAlert("firing", java.util.Map.of("alertname", "A", "x", "1"), null,
				Instant.now(), null, null, null);
		AlertmanagerAlert b = new AlertmanagerAlert("firing", new java.util.TreeMap<>(java.util.Map.of("x", "1",
				"alertname", "A")), null, Instant.now(), null, null, "");

		assertThat(a.effectiveFingerprint()).startsWith("sha256:").isEqualTo(b.effectiveFingerprint());
	}

}
