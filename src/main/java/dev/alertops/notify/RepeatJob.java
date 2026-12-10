package dev.alertops.notify;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Adds repeat deliveries for occurrences that are still open (firing, or awaiting a manual
 * resolve) one repeat interval after the last firing or repeat delivery. A repeat that was
 * skipped because of a silence still counts, so repeats resume once the silence ends. With
 * several instances, a transaction-scoped advisory lock lets only one of them do this.
 */
@Component
public class RepeatJob {

	private static final Logger log = LoggerFactory.getLogger(RepeatJob.class);

	private final NotificationRepository notifications;

	private final DeliveryRepository deliveries;

	private final NotificationPlanner planner;

	private final JdbcClient jdbc;

	private final TransactionTemplate transaction;

	private final Clock clock;

	public RepeatJob(NotificationRepository notifications, DeliveryRepository deliveries,
			NotificationPlanner planner, JdbcClient jdbc, TransactionTemplate transaction, Clock clock) {
		this.notifications = notifications;
		this.deliveries = deliveries;
		this.planner = planner;
		this.jdbc = jdbc;
		this.transaction = transaction;
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "${alertops.notifications.repeat-check-interval:30s}",
			initialDelayString = "${alertops.notifications.repeat-check-interval:30s}")
	void scheduled() {
		run();
	}

	/**
	 * Adds the repeats that are due.
	 * @return the number of deliveries added
	 */
	public int run() {
		Integer added = this.transaction.execute(status -> enqueueDue());
		return (added != null) ? added : 0;
	}

	private int enqueueDue() {
		boolean locked = this.jdbc.sql("select pg_try_advisory_xact_lock(hashtext('alertops.notification-repeat'))")
			.query(Boolean.class)
			.single();
		if (!locked) {
			return 0;
		}
		Instant now = this.clock.instant();
		int added = 0;
		for (Notification n : this.notifications.findEnabled()) {
			if (!n.repeats()) {
				continue;
			}
			for (long occurrenceId : this.deliveries.findDueForRepeat(n.id(), now.minus(n.repeatInterval()))) {
				added += this.planner.repeat(n, occurrenceId, now);
			}
		}
		if (added > 0) {
			log.debug("Queued {} repeat notification(s)", added);
		}
		return added;
	}

}
