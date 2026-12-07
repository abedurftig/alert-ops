package dev.alertops.retention;

import java.time.Clock;
import java.time.Instant;

import dev.alertops.alert.AlertRepository;
import dev.alertops.config.AlertOpsProperties;
import dev.alertops.ingest.InputEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes old raw input events and old closed occurrences. Open occurrences (firing or
 * awaiting manual resolution) are never deleted.
 */
@Component
public class RetentionJob {

	private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

	private final InputEventRepository inputEvents;

	private final AlertRepository alerts;

	private final AlertOpsProperties.Retention retention;

	private final Clock clock;

	public RetentionJob(InputEventRepository inputEvents, AlertRepository alerts, AlertOpsProperties properties,
			Clock clock) {
		this.inputEvents = inputEvents;
		this.alerts = alerts;
		this.retention = properties.retention();
		this.clock = clock;
	}

	@Scheduled(cron = "${alertops.retention.cron:0 15 3 * * *}")
	@Transactional
	public void purge() {
		Instant now = this.clock.instant();
		int occurrences = this.alerts.deleteClosedEndedBefore(now.minus(this.retention.resolvedOccurrences()));
		int inputEvents = this.inputEvents.deleteReceivedBefore(now.minus(this.retention.inputEvents()));
		log.info("Retention: deleted {} closed occurrences and {} input events", occurrences, inputEvents);
	}

}
