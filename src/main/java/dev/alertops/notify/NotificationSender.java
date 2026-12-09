package dev.alertops.notify;

/**
 * Sends notification messages to one kind of output. The dispatcher uses the first sender
 * (in {@link org.springframework.core.annotation.Order} order) that supports an output's
 * type; throwing marks the attempt as failed and it is retried later.
 */
public interface NotificationSender {

	boolean supports(NotificationOutput.Type type);

	void send(NotificationOutput output, NotificationMessage message) throws Exception;

}
