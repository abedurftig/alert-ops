package dev.alertops.notify;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dev.alertops.rule.MatchOp;
import dev.alertops.rule.Matcher;
import dev.alertops.rule.RuleForm.MatcherRow;
import dev.alertops.support.Durations;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Form backing object for creating and editing a notification. Outputs are entered as one
 * field per type (empty = not used); matcher rows are bound like in the rule editor.
 */
public class NotificationForm {

	private Long id;

	@NotBlank
	@Size(max = 200)
	private String name;

	private boolean enabled = true;

	private List<MatcherRow> matchers = new ArrayList<>();

	@Size(max = 2000)
	private String emailTo;

	@Size(max = 2000)
	private String teamsChannel;

	private String repeatInterval;

	private boolean notifyResolved;

	@Min(2)
	@Max(10_000)
	private Integer flapCount;

	private String flapWindow;

	/** A new notification for alerts with these label values, e.g. those of an aggregation group. */
	public static NotificationForm of(Map<String, String> labels) {
		NotificationForm form = new NotificationForm();
		labels.forEach((label, value) -> form.matchers.add(new MatcherRow(label, MatchOp.EQUAL.symbol(), value)));
		if (form.matchers.isEmpty()) {
			form.matchers.add(new MatcherRow("namespace", MatchOp.EQUAL.symbol(), ""));
		}
		if (labels.containsKey("alertname")) {
			form.name = labels.get("alertname");
		}
		return form;
	}

	public static NotificationForm from(Notification n) {
		NotificationForm form = new NotificationForm();
		form.id = n.id();
		form.name = n.name();
		form.enabled = n.enabled();
		n.matchers().forEach(m -> form.matchers.add(new MatcherRow(m.label(), m.op().symbol(), m.value())));
		for (NotificationOutput output : n.outputs()) {
			switch (output.type()) {
				case EMAIL -> form.emailTo = output.target();
				case TEAMS -> form.teamsChannel = output.target();
			}
		}
		form.repeatInterval = Durations.format(n.repeatInterval());
		form.notifyResolved = n.notifyResolved();
		form.flapCount = n.flapCount();
		form.flapWindow = Durations.format(n.flapWindow());
		return form;
	}

	public boolean isNew() {
		return this.id == null;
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

	public List<NotificationOutput> toOutputs() {
		List<NotificationOutput> outputs = new ArrayList<>();
		if (!isBlank(this.emailTo)) {
			outputs.add(new NotificationOutput(NotificationOutput.Type.EMAIL,
					String.join(", ", new NotificationOutput(NotificationOutput.Type.EMAIL, this.emailTo).recipients())));
		}
		if (!isBlank(this.teamsChannel)) {
			outputs.add(new NotificationOutput(NotificationOutput.Type.TEAMS, this.teamsChannel.strip()));
		}
		return outputs;
	}

	public boolean hasFlapSettings() {
		return this.flapCount != null || !isBlank(this.flapWindow);
	}

	public Notification toNotification(String user) {
		return new Notification(this.id, this.name.strip(), this.enabled, toMatchers(), toOutputs(),
				Durations.parse(this.repeatInterval), this.notifyResolved, hasFlapSettings() ? this.flapCount : null,
				hasFlapSettings() ? Durations.parse(this.flapWindow) : null, user, null, null, null);
	}

	static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

	public Long getId() {
		return this.id;
	}

	public void setId(Long id) {
		this.id = id;
	}

	public String getName() {
		return this.name;
	}

	public void setName(String name) {
		this.name = name;
	}

	public boolean isEnabled() {
		return this.enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public List<MatcherRow> getMatchers() {
		return this.matchers;
	}

	public void setMatchers(List<MatcherRow> matchers) {
		this.matchers = matchers;
	}

	public String getEmailTo() {
		return this.emailTo;
	}

	public void setEmailTo(String emailTo) {
		this.emailTo = emailTo;
	}

	public String getTeamsChannel() {
		return this.teamsChannel;
	}

	public void setTeamsChannel(String teamsChannel) {
		this.teamsChannel = teamsChannel;
	}

	public String getRepeatInterval() {
		return this.repeatInterval;
	}

	public void setRepeatInterval(String repeatInterval) {
		this.repeatInterval = repeatInterval;
	}

	public boolean isNotifyResolved() {
		return this.notifyResolved;
	}

	public void setNotifyResolved(boolean notifyResolved) {
		this.notifyResolved = notifyResolved;
	}

	public Integer getFlapCount() {
		return this.flapCount;
	}

	public void setFlapCount(Integer flapCount) {
		this.flapCount = flapCount;
	}

	public String getFlapWindow() {
		return this.flapWindow;
	}

	public void setFlapWindow(String flapWindow) {
		this.flapWindow = flapWindow;
	}

}
