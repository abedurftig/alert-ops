package dev.alertops.notify;

import java.time.Instant;
import java.util.Map;

/**
 * One message for one output of a notification.
 *
 * @param notificationName name of the notification, for lists
 * @param alertname name of the alert of the occurrence, for lists
 * @param labels labels of the occurrence, used to limit lists to the user's access scope
 */
public record Delivery(long id, long notificationId, String notificationName, long occurrenceId, String alertname,
		Map<String, String> labels, DeliveryKind kind, int outputIndex, NotificationOutput output, String groupKey,
		String detail, DeliveryStatus status, int attempts, Instant nextAttemptAt, Instant createdAt, Instant sentAt,
		String error) {

}
