package dev.alertops.notify;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import dev.alertops.matcher.Matcher;
import dev.alertops.support.Durations;

/**
 * Tells someone about alerts whose labels match all {@link #matchers()}.
 *
 * <p>
 * Without a flap threshold, every new firing occurrence is notified, optionally repeated
 * every {@code repeatInterval} while it stays open and followed by a resolved message. With
 * a threshold ({@code flapCount} firings within {@code flapWindow} in one aggregation group),
 * only crossing the threshold is notified, at most once per window and group.
 */
public record Notification(Long id, String name, boolean enabled, List<Matcher> matchers,
		List<NotificationOutput> outputs, Duration repeatInterval, boolean notifyResolved, Integer flapCount,
		Duration flapWindow, String createdBy, Instant createdAt, String updatedBy, Instant updatedAt) {

	public Notification {
		matchers = List.copyOf(matchers);
		outputs = List.copyOf(outputs);
	}

	public boolean isFlapMode() {
		return this.flapCount != null && this.flapWindow != null;
	}

	public boolean repeats() {
		return this.repeatInterval != null && !isFlapMode();
	}

	public boolean sendsResolved() {
		return this.notifyResolved && !isFlapMode();
	}

	/** E.g. {@code every firing · repeat every 4h · resolved} or {@code flapping: 5× in 2h}. */
	public String triggersText() {
		if (isFlapMode()) {
			return "flapping: " + this.flapCount + "× in " + Durations.format(this.flapWindow) + " per group";
		}
		StringBuilder text = new StringBuilder("every firing");
		if (this.repeatInterval != null) {
			text.append(" · repeat every ").append(Durations.format(this.repeatInterval));
		}
		if (this.notifyResolved) {
			text.append(" · resolved");
		}
		return text.toString();
	}

	public String matchersText() {
		return this.matchers.stream().map(Matcher::toString).collect(Collectors.joining(", ", "{", "}"));
	}

	public Compiled compile() {
		return new Compiled(this, this.matchers.stream().map(Matcher::compile).toList());
	}

	public record Compiled(Notification notification, List<Matcher.Compiled> matchers) {

		public boolean matches(Map<String, String> labels) {
			return this.matchers.stream().allMatch(m -> m.test(labels));
		}

	}

}
