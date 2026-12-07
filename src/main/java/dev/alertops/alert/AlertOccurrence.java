package dev.alertops.alert;

import java.time.Instant;
import java.util.Map;

public record AlertOccurrence(long id, String fingerprint, String alertname, Map<String, String> labels,
		Map<String, String> annotations, String generatorUrl, Instant startsAt, Instant endsAt,
		Instant firstNotifiedAt, Instant lastNotifiedAt, int notifyCount, AlertState state, Long ruleId,
		String ruleName, boolean sticky, Instant resolvedUpstreamAt, String resolvedBy, Instant resolvedAt,
		String resolveComment) {

	/** Sticky alerts (and those already awaiting confirmation) can be resolved by an operator. */
	public boolean isManuallyResolvable() {
		return this.state == AlertState.AWAITING_MANUAL_RESOLVE || (this.state == AlertState.FIRING && this.sticky);
	}

	public String summary() {
		String summary = this.annotations.get("summary");
		if (summary == null || summary.isBlank()) {
			summary = this.annotations.get("description");
		}
		return (summary != null) ? summary : "";
	}

	public String severity() {
		return this.labels.getOrDefault("severity", "");
	}

}
