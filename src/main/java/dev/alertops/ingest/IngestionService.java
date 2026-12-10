package dev.alertops.ingest;

import java.time.Clock;
import java.time.Instant;

import dev.alertops.alert.AlertEvent;
import dev.alertops.alert.AlertRepository;
import dev.alertops.alert.AlertRepository.UpsertResult;
import dev.alertops.alert.OccurrenceUpsert;
import dev.alertops.notify.NotificationPlanner;
import dev.alertops.rule.RuleMatch;
import dev.alertops.rule.RuleMatcher;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores an Alertmanager webhook call as an input event and merges each contained alert into its
 * occurrence (firing episode). Idempotent: repeated or retried webhook calls only bump
 * the event counters of an occurrence. New firings and resolves queue notifications in the
 * same transaction (see {@link NotificationPlanner}).
 */
@Service
public class IngestionService {

	private final InputEventRepository inputEvents;

	private final AlertRepository alerts;

	private final RuleMatcher ruleMatcher;

	private final NotificationPlanner notifications;

	private final Clock clock;

	public IngestionService(InputEventRepository inputEvents, AlertRepository alerts, RuleMatcher ruleMatcher,
			NotificationPlanner notifications, Clock clock) {
		this.inputEvents = inputEvents;
		this.alerts = alerts;
		this.ruleMatcher = ruleMatcher;
		this.notifications = notifications;
		this.clock = clock;
	}

	@Transactional
	public IngestResult ingest(AlertmanagerPayload payload, String rawJson) {
		Instant now = this.clock.instant();
		long inputEventId = this.inputEvents.insert(payload, rawJson, now);
		int firing = 0;
		int resolved = 0;
		for (AlertmanagerAlert alert : payload.alerts()) {
			RuleMatch rule = this.ruleMatcher.match(alert.labels());
			OccurrenceUpsert upsert = new OccurrenceUpsert(alert.effectiveFingerprint(), alert.alertname(),
					alert.labels(), alert.annotations(), alert.generatorURL(), alert.startsAt(),
					alert.effectiveEndsAt(), rule.ruleId(), rule.sticky(), now);
			UpsertResult result;
			AlertEvent.Type type;
			if (alert.isResolved()) {
				result = this.alerts.upsertResolved(upsert);
				type = AlertEvent.Type.RESOLVED;
				resolved++;
			}
			else {
				result = this.alerts.upsertFiring(upsert);
				type = AlertEvent.Type.FIRING;
				firing++;
			}
			this.alerts.insertEvent(result.id(), inputEventId, now, type, null,
					rule.isDefault() ? null : "rule: " + rule.ruleName());
			this.notifications.occurrenceUpdated(result, alert.labels(), rule, now);
		}
		return new IngestResult(inputEventId, firing, resolved);
	}

	public record IngestResult(long inputEventId, int firing, int resolved) {
	}

}
