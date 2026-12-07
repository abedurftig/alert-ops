package dev.alertops.alert;

import java.time.Instant;
import java.util.Map;

import dev.alertops.rule.RuleMatch;

/**
 * Data from one alert in an Alertmanager notification, ready to be merged into
 * {@code alert_occurrence}.
 */
public record OccurrenceUpsert(String fingerprint, String alertname, Map<String, String> labels,
		Map<String, String> annotations, String generatorUrl, Instant startsAt, Instant endsAt, RuleMatch rule,
		Instant receivedAt) {

}
