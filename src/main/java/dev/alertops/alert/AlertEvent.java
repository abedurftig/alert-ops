package dev.alertops.alert;

import java.time.Instant;

public record AlertEvent(long id, long occurrenceId, Long notificationId, Instant occurredAt, Type type, String actor,
		String detail) {

	public enum Type {

		FIRING, RESOLVED, MANUAL_RESOLVE

	}

}
