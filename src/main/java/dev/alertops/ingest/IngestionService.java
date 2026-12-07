package dev.alertops.ingest;

import java.time.Clock;
import java.time.Instant;

import dev.alertops.alert.AlertEvent;
import dev.alertops.alert.AlertRepository;
import dev.alertops.alert.OccurrenceUpsert;
import dev.alertops.rule.RuleMatch;
import dev.alertops.rule.RuleMatcher;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores an Alertmanager notification and merges each contained alert into its
 * occurrence (firing episode). Idempotent: repeated or retried notifications only bump
 * the notification counters of an occurrence.
 */
@Service
public class IngestionService {

	private final NotificationRepository notifications;

	private final AlertRepository alerts;

	private final RuleMatcher ruleMatcher;

	private final Clock clock;

	public IngestionService(NotificationRepository notifications, AlertRepository alerts, RuleMatcher ruleMatcher,
			Clock clock) {
		this.notifications = notifications;
		this.alerts = alerts;
		this.ruleMatcher = ruleMatcher;
		this.clock = clock;
	}

	@Transactional
	public IngestResult ingest(AlertmanagerPayload payload, String rawJson) {
		Instant now = this.clock.instant();
		long notificationId = this.notifications.insert(payload, rawJson, now);
		int firing = 0;
		int resolved = 0;
		for (AlertmanagerAlert alert : payload.alerts()) {
			RuleMatch rule = this.ruleMatcher.match(alert.labels());
			OccurrenceUpsert upsert = new OccurrenceUpsert(alert.effectiveFingerprint(), alert.alertname(),
					alert.labels(), alert.annotations(), alert.generatorURL(), alert.startsAt(),
					alert.effectiveEndsAt(), rule, now);
			long occurrenceId;
			AlertEvent.Type type;
			if (alert.isResolved()) {
				occurrenceId = this.alerts.upsertResolved(upsert);
				type = AlertEvent.Type.RESOLVED;
				resolved++;
			}
			else {
				occurrenceId = this.alerts.upsertFiring(upsert);
				type = AlertEvent.Type.FIRING;
				firing++;
			}
			this.alerts.insertEvent(occurrenceId, notificationId, now, type, null,
					rule.isDefault() ? null : "rule: " + rule.ruleName());
		}
		return new IngestResult(notificationId, firing, resolved);
	}

	public record IngestResult(long notificationId, int firing, int resolved) {
	}

}
