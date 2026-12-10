package dev.alertops.silence;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import dev.alertops.matcher.Matcher;

/**
 * Mutes alerts whose labels match all {@link #matchers()} while the silence is active
 * ({@code startsAt <= now < endsAt}). A silence is not linked to any alert: whether an
 * alert or an aggregation group is silenced is always computed from the matchers.
 */
public record Silence(Long id, List<Matcher> matchers, Instant startsAt, Instant endsAt, String comment,
		String createdBy, Instant createdAt, String expiredBy, Instant expiredAt, String updatedBy,
		Instant updatedAt) {

	public Silence {
		matchers = List.copyOf(matchers);
	}

	public boolean isActive(Instant now) {
		return !this.startsAt.isAfter(now) && this.endsAt.isAfter(now);
	}

	public boolean isPending(Instant now) {
		return this.startsAt.isAfter(now);
	}

	public boolean isExpired(Instant now) {
		return !this.endsAt.isAfter(now);
	}

	/** Edited after it was created. */
	public boolean wasEdited() {
		return this.updatedBy != null;
	}

	/** Expired by a user before its planned end. */
	public boolean wasExpiredManually() {
		return this.expiredBy != null;
	}

	public String matchersText() {
		return this.matchers.stream().map(Matcher::toString).collect(Collectors.joining(", ", "{", "}"));
	}

	/** Short description for tooltips: {@code #3 {alertname="X"} – comment}. */
	public String describe() {
		return "#" + this.id + " " + matchersText() + " – " + this.comment;
	}

	public Compiled compile() {
		return new Compiled(this, this.matchers.stream().map(Matcher::compile).toList());
	}

	/**
	 * A silence with compiled matchers.
	 */
	public record Compiled(Silence silence, List<Matcher.Compiled> matchers) {

		/** Whether an alert with these (complete) labels is muted by this silence. */
		public boolean matchesAlert(Map<String, String> labels) {
			return this.matchers.stream().allMatch(m -> m.test(labels));
		}

		/**
		 * Whether an aggregation group with these group-by label values is muted: every
		 * matcher must refer to one of the group's labels and match its value. Labels of the
		 * group that the silence does not mention are ignored, so a silence with fewer
		 * matchers covers more groups. A matcher on a label that is not part of the group
		 * cannot be decided for the group as a whole and does not match.
		 */
		public boolean matchesGroup(Map<String, String> groupLabels) {
			return this.matchers.stream()
				.allMatch(m -> groupLabels.containsKey(m.matcher().label()) && m.test(groupLabels));
		}

	}

}
