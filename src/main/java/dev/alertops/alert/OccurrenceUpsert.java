package dev.alertops.alert;

import java.time.Instant;
import java.util.Map;

/**
 * Data from one alert in an Alertmanager notification, ready to be merged into
 * {@code alert_occurrence}.
 *
 * @param ruleId the matching handling rule, or {@code null} for the built-in default
 * @param sticky whether the matching rule makes the alert sticky
 */
public record OccurrenceUpsert(String fingerprint, String alertname, Map<String, String> labels,
		Map<String, String> annotations, String generatorUrl, Instant startsAt, Instant endsAt, Long ruleId,
		boolean sticky, Instant receivedAt) {

}
