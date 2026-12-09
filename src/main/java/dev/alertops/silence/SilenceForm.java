package dev.alertops.silence;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import dev.alertops.rule.MatchOp;
import dev.alertops.rule.Matcher;
import dev.alertops.rule.RuleForm.MatcherRow;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Form backing object for creating and editing a silence. When editing, an empty duration
 * keeps the current end; otherwise the silence ends that long from now. Matcher rows are
 * bound with indexed names ({@code matchers[3].label}) like in the rule editor; removed rows
 * leave gaps.
 */
public class SilenceForm {

	/** Durations offered in the form (those above the configured maximum are hidden). */
	public static final List<String> DURATIONS = List.of("1h", "2h", "4h", "8h", "12h", "1d", "2d", "3d", "7d", "14d",
			"30d");

	public static final String DEFAULT_DURATION = "2h";

	private static final Pattern DURATION = Pattern.compile("(\\d{1,4})([mhd])");

	private Long id;

	private List<MatcherRow> matchers = new ArrayList<>();

	private String duration = DEFAULT_DURATION;

	@NotBlank
	@Size(max = 2000)
	private String comment;

	/** A form with one equality matcher per label, e.g. the label values of an aggregation group. */
	public static SilenceForm of(Map<String, String> labels) {
		SilenceForm form = new SilenceForm();
		labels.forEach((label, value) -> form.matchers.add(new MatcherRow(label, MatchOp.EQUAL.symbol(), value)));
		if (form.matchers.isEmpty()) {
			form.matchers.add(new MatcherRow("alertname", MatchOp.EQUAL.symbol(), ""));
		}
		return form;
	}

	/** A form for editing the silence; the duration is left empty to keep its end. */
	public static SilenceForm from(Silence silence) {
		SilenceForm form = new SilenceForm();
		form.id = silence.id();
		silence.matchers()
			.forEach(m -> form.matchers.add(new MatcherRow(m.label(), m.op().symbol(), m.value())));
		form.duration = "";
		form.comment = silence.comment();
		return form;
	}

	public boolean isNew() {
		return this.id == null;
	}

	/** Whether the end of an edited silence stays as it is. */
	public boolean keepsEnd() {
		return !isNew() && (this.duration == null || this.duration.isBlank());
	}

	/** Matcher rows that were actually filled in (removed rows leave null gaps). */
	public List<MatcherRow> filledMatchers() {
		return this.matchers.stream()
			.filter(row -> row != null && row.getLabel() != null && !row.getLabel().isBlank())
			.toList();
	}

	public List<Matcher> toMatchers() {
		return filledMatchers().stream()
			.map(row -> new Matcher(row.getLabel().trim(), MatchOp.fromSymbol(row.getOp()), row.getValue()))
			.toList();
	}

	/** The duration as entered ({@code 90m}, {@code 4h}, {@code 7d}), or {@code null} if it cannot be parsed. */
	public Duration parsedDuration() {
		return parseDuration(this.duration);
	}

	static Duration parseDuration(String value) {
		if (value == null) {
			return null;
		}
		java.util.regex.Matcher m = DURATION.matcher(value.strip());
		if (!m.matches()) {
			return null;
		}
		long amount = Long.parseLong(m.group(1));
		return switch (m.group(2)) {
			case "m" -> Duration.ofMinutes(amount);
			case "h" -> Duration.ofHours(amount);
			default -> Duration.ofDays(amount);
		};
	}

	public Long getId() {
		return this.id;
	}

	public void setId(Long id) {
		this.id = id;
	}

	public List<MatcherRow> getMatchers() {
		return this.matchers;
	}

	public void setMatchers(List<MatcherRow> matchers) {
		this.matchers = matchers;
	}

	public String getDuration() {
		return this.duration;
	}

	public void setDuration(String duration) {
		this.duration = duration;
	}

	public String getComment() {
		return this.comment;
	}

	public void setComment(String comment) {
		this.comment = comment;
	}

}
