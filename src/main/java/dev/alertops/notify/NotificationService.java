package dev.alertops.notify;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

import dev.alertops.alert.AccessScope;
import dev.alertops.matcher.MatcherValidation;
import dev.alertops.support.Durations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.Errors;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Manages notifications. Users restricted to clusters or namespaces only see and change
 * notifications whose matchers confine them to their scope (see {@link AccessScope#confines}).
 */
@Service
public class NotificationService {

	private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

	private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

	private static final Duration MIN_REPEAT = Duration.ofMinutes(5);

	private static final Duration MAX_FLAP_WINDOW = Duration.ofDays(7);

	private static final int RECENT_DELIVERIES = 100;

	private final NotificationRepository repository;

	private final DeliveryRepository deliveries;

	private final NotificationMatcher matcher;

	private final Clock clock;

	public NotificationService(NotificationRepository repository, DeliveryRepository deliveries,
			NotificationMatcher matcher, Clock clock) {
		this.repository = repository;
		this.deliveries = deliveries;
		this.matcher = matcher;
		this.clock = clock;
	}

	public List<Notification> findVisible(AccessScope scope) {
		return this.repository.findAll().stream().filter(n -> scope.confines(n.matchers())).toList();
	}

	/** Recent deliveries for alerts the user may see. */
	public List<Delivery> recentDeliveries(AccessScope scope) {
		return this.deliveries.findRecent(RECENT_DELIVERIES).stream().filter(d -> scope.allows(d.labels())).toList();
	}

	public List<Delivery> deliveriesFor(long occurrenceId) {
		return this.deliveries.findByOccurrence(occurrenceId);
	}

	/** @throws NotificationNotFoundException if it does not exist or is outside the scope */
	public Notification find(long id, AccessScope scope) {
		return this.repository.findById(id)
			.filter(n -> scope.confines(n.matchers()))
			.orElseThrow(() -> new NotificationNotFoundException(id));
	}

	/** Validates what bean validation cannot: matchers, outputs, durations and the user's scope. */
	public void validate(NotificationForm form, AccessScope scope, Errors errors) {
		MatcherValidation.validate(form.getMatchers(), errors);
		if (form.filledMatchers().isEmpty()) {
			errors.reject("matchers.required", "At least one matcher is required");
		}
		if (NotificationForm.isBlank(form.getEmailTo()) && NotificationForm.isBlank(form.getTeamsChannel())) {
			errors.reject("outputs.required", "Enter email recipients, a Teams channel or both");
		}
		if (!NotificationForm.isBlank(form.getEmailTo())) {
			new NotificationOutput(NotificationOutput.Type.EMAIL, form.getEmailTo()).recipients()
				.stream()
				.filter(a -> !EMAIL.matcher(a).matches())
				.findFirst()
				.ifPresent(a -> errors.rejectValue("emailTo", "invalid", "Not an email address: " + a));
		}
		if (!NotificationForm.isBlank(form.getRepeatInterval())) {
			Duration repeat = Durations.parse(form.getRepeatInterval());
			if (repeat == null) {
				errors.rejectValue("repeatInterval", "invalid", "Enter a duration such as 30m, 4h or 1d");
			}
			else if (repeat.compareTo(MIN_REPEAT) < 0) {
				errors.rejectValue("repeatInterval", "tooShort", "Repeat at most every 5 minutes");
			}
		}
		if (form.hasFlapSettings()) {
			if (form.getFlapCount() == null && !errors.hasFieldErrors("flapCount")) {
				errors.rejectValue("flapCount", "required", "Enter how many firings count as flapping");
			}
			Duration window = Durations.parse(form.getFlapWindow());
			if (window == null || window.isZero()) {
				errors.rejectValue("flapWindow", "invalid", "Enter a time window such as 2h or 1d");
			}
			else if (window.compareTo(MAX_FLAP_WINDOW) > 0) {
				errors.rejectValue("flapWindow", "tooLong", "The window may be at most 7 days");
			}
		}
		if (!errors.hasErrors() && !scope.confines(form.toMatchers())) {
			errors.reject("scope", scope.confinementHint());
		}
	}

	/** @throws DuplicateNameException if another notification has the name */
	@Transactional
	public long create(NotificationForm form, String user) {
		try {
			long id = this.repository.insert(form.toNotification(user), this.clock.instant());
			log.info("Notification {} '{}' created by {}", id, form.getName(), user);
			return id;
		}
		catch (DuplicateKeyException ex) {
			throw new DuplicateNameException();
		}
		finally {
			this.matcher.invalidate();
		}
	}

	/**
	 * @throws NotificationNotFoundException if it does not exist or is outside the scope
	 * @throws DuplicateNameException if another notification has the name
	 */
	@Transactional
	public void update(long id, NotificationForm form, AccessScope scope, String user) {
		find(id, scope);
		form.setId(id);
		try {
			this.repository.update(form.toNotification(user), user, this.clock.instant());
			log.info("Notification {} '{}' updated by {}", id, form.getName(), user);
		}
		catch (DuplicateKeyException ex) {
			throw new DuplicateNameException();
		}
		finally {
			this.matcher.invalidate();
		}
	}

	@Transactional
	public Notification setEnabled(long id, boolean enabled, AccessScope scope, String user) {
		Notification n = find(id, scope);
		this.repository.setEnabled(id, enabled, user, this.clock.instant());
		this.matcher.invalidate();
		log.info("Notification {} '{}' {} by {}", id, n.name(), enabled ? "enabled" : "disabled", user);
		return n;
	}

	/** Deletes the notification and its delivery history. */
	@Transactional
	public Notification delete(long id, AccessScope scope, String user) {
		Notification n = find(id, scope);
		this.repository.delete(id);
		this.matcher.invalidate();
		log.info("Notification {} '{}' deleted by {}", id, n.name(), user);
		return n;
	}

	@ResponseStatus(HttpStatus.NOT_FOUND)
	public static class NotificationNotFoundException extends RuntimeException {

		public NotificationNotFoundException(long id) {
			super("Notification " + id + " not found");
		}

	}

	public static class DuplicateNameException extends RuntimeException {

		public DuplicateNameException() {
			super("A notification with this name already exists");
		}

	}

}
