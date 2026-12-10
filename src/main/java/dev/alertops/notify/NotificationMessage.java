package dev.alertops.notify;

/**
 * A rendered notification, independent of the output it is sent to.
 *
 * @param link absolute or app-relative link to the alert
 */
public record NotificationMessage(String subject, String body, String link) {

}
