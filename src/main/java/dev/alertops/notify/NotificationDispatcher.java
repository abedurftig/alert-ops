package dev.alertops.notify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import dev.alertops.alert.AlertOccurrence;
import dev.alertops.alert.AlertRepository;
import dev.alertops.config.AlertOpsProperties;
import dev.alertops.silence.Silence;
import dev.alertops.silence.SilenceService;
import dev.alertops.support.Durations;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends pending deliveries (the outbox in {@code notification_delivery}).
 *
 * <p>
 * Deliveries are sent right after the transaction that added them commits (on a virtual
 * thread, so ingestion never waits for mail servers or Teams). A poller picks up retries
 * and anything left behind, e.g. after a restart. Due deliveries are locked with
 * {@code for update skip locked}, so several instances never send the same one.
 *
 * <p>
 * Silences and the notification's enabled flag are checked when sending, not when the
 * delivery was added: a silence created in between still applies. Skipped deliveries keep
 * the reason as their status.
 */
@Component
public class NotificationDispatcher {

	private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

	private static final int BATCH_SIZE = 50;

	private static final Duration FIRST_RETRY = Duration.ofSeconds(30);

	private static final Duration MAX_RETRY = Duration.ofHours(1);

	private final DeliveryRepository deliveries;

	private final NotificationRepository notifications;

	private final AlertRepository alerts;

	private final SilenceService silences;

	private final List<NotificationSender> senders;

	private final TransactionTemplate transaction;

	private final Clock clock;

	private final AlertOpsProperties.Notifications properties;

	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

	private final AtomicBoolean running = new AtomicBoolean();

	private final AtomicBoolean again = new AtomicBoolean();

	/** One dispatch at a time in this instance; other instances are kept apart by row locks. */
	private final ReentrantLock dispatching = new ReentrantLock();

	public NotificationDispatcher(DeliveryRepository deliveries, NotificationRepository notifications,
			AlertRepository alerts, SilenceService silences, List<NotificationSender> senders,
			TransactionTemplate transaction, Clock clock, AlertOpsProperties properties) {
		this.deliveries = deliveries;
		this.notifications = notifications;
		this.alerts = alerts;
		this.silences = silences;
		this.senders = senders;
		this.transaction = transaction;
		this.clock = clock;
		this.properties = properties.notifications();
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onEnqueued(DeliveriesEnqueued event) {
		wakeUp();
	}

	/** Sends due deliveries soon on a background thread. */
	public void wakeUp() {
		this.executor.execute(this::drain);
	}

	@Scheduled(fixedDelayString = "${alertops.notifications.poll-interval:15s}",
			initialDelayString = "${alertops.notifications.poll-interval:15s}")
	void poll() {
		drain();
	}

	/**
	 * Runs {@link #dispatchDue()} on one thread at a time; wake-ups while it runs make it go
	 * round once more instead of starting in parallel.
	 */
	private void drain() {
		this.again.set(true);
		while (this.again.get() && this.running.compareAndSet(false, true)) {
			try {
				while (this.again.getAndSet(false)) {
					dispatchDue();
				}
			}
			catch (RuntimeException ex) {
				log.error("Sending notifications failed", ex);
			}
			finally {
				this.running.set(false);
			}
		}
	}

	/**
	 * Sends all deliveries that are due, in batches.
	 * @return the number of deliveries handled (sent, skipped or failed)
	 */
	public int dispatchDue() {
		this.dispatching.lock();
		try {
			int total = 0;
			int handled;
			do {
				Integer batch = this.transaction.execute(status -> dispatchBatch());
				handled = (batch != null) ? batch : 0;
				total += handled;
			}
			while (handled == BATCH_SIZE);
			return total;
		}
		finally {
			this.dispatching.unlock();
		}
	}

	private int dispatchBatch() {
		Instant now = this.clock.instant();
		List<Delivery> due = this.deliveries.lockDue(now, BATCH_SIZE);
		if (due.isEmpty()) {
			return 0;
		}
		List<Silence.Compiled> activeSilences = this.silences.active();
		Map<Long, Optional<Notification>> notificationCache = new HashMap<>();
		for (Delivery delivery : due) {
			Optional<Notification> notification = notificationCache.computeIfAbsent(delivery.notificationId(),
					this.notifications::findById);
			Optional<AlertOccurrence> occurrence = this.alerts.findById(delivery.occurrenceId());
			if (notification.isEmpty() || !notification.get().enabled() || occurrence.isEmpty()) {
				this.deliveries.markDone(delivery.id(), DeliveryStatus.SKIPPED_DISABLED, now);
				continue;
			}
			if (!SilenceService.matchingAlert(activeSilences, occurrence.get().labels()).isEmpty()) {
				this.deliveries.markDone(delivery.id(), DeliveryStatus.SKIPPED_SILENCED, now);
				continue;
			}
			send(delivery, render(delivery, notification.get(), occurrence.get(), now), now);
		}
		return due.size();
	}

	private void send(Delivery delivery, NotificationMessage message, Instant now) {
		try {
			NotificationSender sender = this.senders.stream()
				.filter(s -> s.supports(delivery.output().type()))
				.findFirst()
				.orElseThrow(() -> new IllegalStateException("No sender for " + delivery.output().type()));
			sender.send(delivery.output(), message);
			this.deliveries.markDone(delivery.id(), DeliveryStatus.SENT, now);
		}
		catch (Exception ex) {
			int attempt = delivery.attempts() + 1;
			Instant retryAt = (attempt < this.properties.maxAttempts()) ? now.plus(backoff(attempt)) : null;
			String error = (ex.getMessage() != null) ? ex.getMessage() : ex.getClass().getSimpleName();
			this.deliveries.markAttemptFailed(delivery.id(), error, retryAt);
			log.warn("Notification delivery {} ({} to {}) failed, attempt {}: {}", delivery.id(),
					delivery.output().type(), delivery.output().target(), attempt,
					(retryAt != null) ? "retrying at " + retryAt : "giving up", ex);
		}
	}

	/** 30s, 1m, 2m, 4m, … up to 1h. */
	static Duration backoff(int attempt) {
		Duration delay = FIRST_RETRY.multipliedBy(1L << Math.min(attempt - 1, 20));
		return (delay.compareTo(MAX_RETRY) > 0) ? MAX_RETRY : delay;
	}

	NotificationMessage render(Delivery delivery, Notification notification, AlertOccurrence alert, Instant now) {
		String summary = alert.annotations().getOrDefault("summary", "");
		String title = switch (delivery.kind()) {
			case FIRING -> alert.sticky() ? "[FIRING, needs manual resolve]" : "[FIRING]";
			case REPEAT -> "[STILL OPEN for " + Durations.format(Duration.between(alert.startsAt(), now)
				.truncatedTo(java.time.temporal.ChronoUnit.MINUTES)) + "]";
			case RESOLVED -> "[RESOLVED]";
			case FLAPPING -> "[FLAPPING]";
		};
		StringBuilder body = new StringBuilder();
		if (delivery.detail() != null) {
			body.append(delivery.detail()).append('\n');
		}
		if (!summary.isBlank()) {
			body.append(summary).append('\n');
		}
		body.append(alert.labels()
			.entrySet()
			.stream()
			.sorted(Map.Entry.comparingByKey())
			.map(e -> e.getKey() + "=\"" + e.getValue() + "\"")
			.collect(Collectors.joining(", ", "{", "}")));
		body.append("\nNotification: ").append(notification.name());
		String base = (this.properties.baseUrl() != null) ? this.properties.baseUrl().replaceAll("/+$", "") : "";
		return new NotificationMessage(title + " " + alert.alertname(), body.toString(),
				base + "/alerts/" + alert.id());
	}

	@PreDestroy
	void shutdown() {
		this.executor.shutdown();
	}

}
