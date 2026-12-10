package dev.alertops.notify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * The enabled notifications whose matchers all match some labels. Compiled notifications
 * are cached; the cache is invalidated on local changes and refreshed periodically so that
 * multiple instances converge.
 */
@Component
public class NotificationMatcher {

	private static final Duration MAX_AGE = Duration.ofSeconds(10);

	private final NotificationRepository repository;

	private final Clock clock;

	private volatile Snapshot snapshot;

	public NotificationMatcher(NotificationRepository repository, Clock clock) {
		this.repository = repository;
		this.clock = clock;
	}

	public List<Notification> matching(Map<String, String> labels) {
		return enabled().stream().filter(n -> n.matches(labels)).map(Notification.Compiled::notification).toList();
	}

	public void invalidate() {
		this.snapshot = null;
	}

	private List<Notification.Compiled> enabled() {
		Snapshot current = this.snapshot;
		Instant now = this.clock.instant();
		if (current == null || current.loadedAt().plus(MAX_AGE).isBefore(now)) {
			current = new Snapshot(this.repository.findEnabled().stream().map(Notification::compile).toList(), now);
			this.snapshot = current;
		}
		return current.notifications();
	}

	private record Snapshot(List<Notification.Compiled> notifications, Instant loadedAt) {
	}

}
