package dev.alertops.notify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Prints notifications to the log (console) instead of sending them. Used for every
 * output type until real email and Teams senders exist; those take precedence.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class LoggingSender implements NotificationSender {

	private static final Logger log = LoggerFactory.getLogger(LoggingSender.class);

	@Override
	public boolean supports(NotificationOutput.Type type) {
		return true;
	}

	@Override
	public void send(NotificationOutput output, NotificationMessage message) {
		String to = (output.type() == NotificationOutput.Type.EMAIL) ? String.join(", ", output.recipients())
				: output.target();
		log.info("NOTIFICATION via {} to {}\n  {}\n  {}\n  {}", output.type().displayName(), to, message.subject(),
				message.body().replace("\n", "\n  "), message.link());
	}

}
