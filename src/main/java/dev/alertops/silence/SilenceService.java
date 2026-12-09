package dev.alertops.silence;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.alertops.alert.AccessScope;
import dev.alertops.alert.LabelFilter;
import dev.alertops.config.AlertOpsProperties;
import dev.alertops.rule.MatchOp;
import dev.alertops.rule.Matcher;
import dev.alertops.rule.MatcherValidation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.Errors;

/**
 * Creates, lists and expires silences and answers "is this alert / group silenced?".
 *
 * <p>
 * Users restricted to clusters or namespaces (see {@link AccessScope}) may only create,
 * see and expire silences that stay inside their scope: for each restricted dimension the
 * silence needs an {@code =} matcher on that label with an allowed value. Because all
 * matchers of a silence must match, such a silence can never mute alerts outside the scope.
 */
@Service
public class SilenceService {

	private static final Logger log = LoggerFactory.getLogger(SilenceService.class);

	private final SilenceRepository repository;

	private final Clock clock;

	private final AlertOpsProperties.Silences properties;

	public SilenceService(SilenceRepository repository, Clock clock, AlertOpsProperties properties) {
		this.repository = repository;
		this.clock = clock;
		this.properties = properties.silences();
	}

	/** The silences that are active now, with compiled matchers. */
	public List<Silence.Compiled> active() {
		return this.repository.findActive(this.clock.instant()).stream().map(Silence::compile).toList();
	}

	/** Active silences that mute an alert with these labels. */
	public List<Silence> matchingAlert(Map<String, String> labels) {
		return matchingAlert(active(), labels);
	}

	public boolean isSilenced(Map<String, String> labels) {
		return !matchingAlert(labels).isEmpty();
	}

	public static List<Silence> matchingAlert(List<Silence.Compiled> active, Map<String, String> labels) {
		return active.stream().filter(s -> s.matchesAlert(labels)).map(Silence.Compiled::silence).toList();
	}

	/** Active silences that mute an aggregation group with these group-by label values. */
	public static List<Silence> matchingGroup(List<Silence.Compiled> active, Map<String, String> groupLabels) {
		return active.stream().filter(s -> s.matchesGroup(groupLabels)).map(Silence.Compiled::silence).toList();
	}

	/** Active and pending silences plus recently ended ones, limited to what the user may see. */
	public Overview overview(AccessScope scope) {
		Instant now = this.clock.instant();
		List<Silence> current = this.repository.findCurrent(now)
			.stream()
			.filter(s -> isWithin(scope, s.matchers()))
			.toList();
		List<Silence> ended = this.repository.findEndedBetween(now.minus(this.properties.expiredShownFor()), now)
			.stream()
			.filter(s -> isWithin(scope, s.matchers()))
			.toList();
		return new Overview(current, ended, this.properties.expiredShownFor(), now);
	}

	/** The durations the form offers: the presets up to the configured maximum. */
	public List<String> durations() {
		return SilenceForm.DURATIONS.stream()
			.filter(d -> SilenceForm.parseDuration(d).compareTo(this.properties.maxDuration()) <= 0)
			.toList();
	}

	public Duration maxDuration() {
		return this.properties.maxDuration();
	}

	/**
	 * Validates what bean validation cannot: matchers (label names, operators, regex
	 * syntax), the duration and the user's access scope.
	 */
	public void validate(SilenceForm form, AccessScope scope, Errors errors) {
		MatcherValidation.validate(form.getMatchers(), errors);
		if (form.filledMatchers().isEmpty()) {
			errors.reject("matchers.required", "At least one matcher is required");
		}
		Duration duration = form.parsedDuration();
		if (form.keepsEnd()) {
			// editing without a new duration: the end stays as it is
		}
		else if (duration == null || duration.isZero()) {
			if (!errors.hasFieldErrors("duration")) {
				errors.rejectValue("duration", "invalid", "Enter a duration such as 90m, 4h or 2d");
			}
		}
		else if (duration.compareTo(this.properties.maxDuration()) > 0) {
			errors.rejectValue("duration", "tooLong",
					"A silence may last at most " + this.properties.maxDuration().toDays() + " days");
		}
		if (!errors.hasErrors() && !isWithin(scope, form.toMatchers())) {
			errors.reject("scope", scopeMessage(scope));
		}
	}

	/** Creates a silence that starts now. The form must have been {@link #validate validated}. */
	@Transactional
	public long create(SilenceForm form, String user) {
		Instant now = this.clock.instant();
		Silence silence = new Silence(null, form.toMatchers(), now, now.plus(form.parsedDuration()),
				form.getComment().strip(), user, now, null, null, null, null);
		long id = this.repository.insert(silence);
		log.info("Silence {} created by {}: {} until {}", id, user, silence.matchersText(), silence.endsAt());
		return id;
	}

	/**
	 * A silence the user may edit: within their scope and not ended yet.
	 * @throws SilenceNotFoundException if it does not exist or is outside the scope
	 * @throws SilenceEndedException if it has already ended
	 */
	public Silence findEditable(long id, AccessScope scope) {
		Silence silence = this.repository.findById(id)
			.filter(s -> isWithin(scope, s.matchers()))
			.orElseThrow(() -> new SilenceNotFoundException(id));
		if (silence.isExpired(this.clock.instant())) {
			throw new SilenceEndedException(id);
		}
		return silence;
	}

	/**
	 * Changes the matchers, comment and (when a duration is given) the end of a silence that
	 * has not ended. The start stays, so the silence keeps its identity and history. The form
	 * must have been {@link #validate validated} against the user's scope, which also keeps
	 * edits by restricted users inside their scope.
	 * @throws SilenceNotFoundException if it does not exist or is outside the scope
	 * @throws SilenceEndedException if it has already ended
	 */
	@Transactional
	public void update(long id, SilenceForm form, AccessScope scope, String user) {
		Silence silence = findEditable(id, scope);
		Instant now = this.clock.instant();
		Instant endsAt = form.keepsEnd() ? silence.endsAt() : now.plus(form.parsedDuration());
		if (endsAt.isBefore(silence.startsAt())) {
			endsAt = silence.startsAt();
		}
		List<Matcher> matchers = form.toMatchers();
		if (!this.repository.update(id, matchers, endsAt, form.getComment().strip(), user, now)) {
			throw new SilenceEndedException(id);
		}
		log.info("Silence {} edited by {}: {} until {}", id, user,
				matchers.stream().map(Matcher::toString).toList(), endsAt);
	}

	/**
	 * Ends a silence now. Silences outside the user's scope are treated as missing.
	 * @return whether the silence was still running; {@code false} if it had already ended
	 */
	@Transactional
	public boolean expire(long id, AccessScope scope, String user) {
		Silence silence = this.repository.findById(id)
			.filter(s -> isWithin(scope, s.matchers()))
			.orElseThrow(() -> new SilenceNotFoundException(id));
		boolean expired = this.repository.expire(silence.id(), user, this.clock.instant());
		if (expired) {
			log.info("Silence {} expired by {}", id, user);
		}
		return expired;
	}

	/**
	 * Whether the matchers confine a silence to the access scope: for each restricted
	 * dimension (cluster, namespace) there is an {@code =} matcher with an allowed value.
	 */
	public static boolean isWithin(AccessScope scope, List<Matcher> matchers) {
		return pinned(scope.clusters(), LabelFilter.CLUSTER, matchers)
				&& pinned(scope.namespaces(), LabelFilter.NAMESPACE, matchers);
	}

	private static boolean pinned(Set<String> allowed, String label, List<Matcher> matchers) {
		return allowed.isEmpty() || matchers.stream()
			.anyMatch(m -> m.op() == MatchOp.EQUAL && m.label().equals(label) && allowed.contains(m.value()));
	}

	private static String scopeMessage(AccessScope scope) {
		StringBuilder message = new StringBuilder("Your access is restricted, so the silence needs ");
		if (!scope.clusters().isEmpty()) {
			message.append("a cluster=\"…\" matcher with one of: ").append(String.join(", ", scope.clusters()));
		}
		if (!scope.clusters().isEmpty() && !scope.namespaces().isEmpty()) {
			message.append(" and ");
		}
		if (!scope.namespaces().isEmpty()) {
			message.append("a namespace=\"…\" matcher with one of: ").append(String.join(", ", scope.namespaces()));
		}
		return message.toString();
	}

	/**
	 * @param current active and pending silences
	 * @param ended silences that ended within {@code endedWithin}
	 */
	public record Overview(List<Silence> current, List<Silence> ended, Duration endedWithin, Instant now) {
	}

	public static class SilenceEndedException extends RuntimeException {

		public SilenceEndedException(long id) {
			super("Silence #" + id + " has already ended.");
		}

	}

	public static class SilenceNotFoundException extends RuntimeException {

		public SilenceNotFoundException(long id) {
			super("Silence " + id + " not found");
		}

	}

}
