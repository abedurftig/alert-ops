package dev.alertops.retention;

import java.time.Clock;
import java.time.Instant;

import dev.alertops.alert.AlertRepository;
import dev.alertops.config.AlertOpsProperties;
import dev.alertops.ingest.InputEventRepository;
import dev.alertops.notify.DeliveryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes old raw input events, old closed occurrences and old notification deliveries. Open occurrences (firing or
 * awaiting manual resolution) are never deleted.
 */
@Component
public class RetentionJob {

	private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

	private final InputEventRepository inputEvents;

	private final AlertRepository alerts;

	private final DeliveryRepository deliveries;

	private final AlertOpsProperties.Retention retention;

	private final AlertOpsProperties.Notifications notifications;

	private final Clock clock;

	public RetentionJob(InputEventRepository inputEvents, AlertRepository alerts, DeliveryRepository deliveries,
			AlertOpsProperties properties, Clock clock) {
		this.inputEvents = inputEvents;
		this.alerts = alerts;
		this.deliveries = deliveries;
		this.retention = properties.retention();
		this.notifications = properties.notifications();
		this.clock = clock;
	}

	@Scheduled(cron = "${alertops.retention.cron:0 15 3 * * *}")
	@Transactional
	public void purge() {
		Instant now = this.clock.instant();
		int occurrences = this.alerts.deleteClosedEndedBefore(now.minus(this.retention.resolvedOccurrences()));
		int inputEvents = this.inputEvents.deleteReceivedBefore(now.minus(this.retention.inputEvents()));
		int deliveries = this.deliveries.deleteCreatedBefore(now.minus(this.notifications.deliveryRetention()));
		log.info("Retention: deleted {} closed occurrences, {} input events and {} notification deliveries",
				occurrences, inputEvents, deliveries);
	}

}
