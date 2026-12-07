package dev.alertops.rule;

import java.util.ArrayList;
import java.util.List;

import dev.alertops.support.Labels;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Mutable form backing object for creating and editing rules. Matcher rows are bound
 * with indexed names ({@code matchers[3].label}); rows removed in the browser leave
 * gaps that are filtered out by {@link #toMatchers()}.
 */
public class RuleForm {

	private Long id;

	@NotBlank
	@Size(max = 200)
	private String name;

	@Size(max = 2000)
	private String description;

	@NotNull
	@Min(0)
	@Max(1_000_000)
	private Integer priority = 100;

	private boolean enabled = true;

	private boolean sticky;

	@NotBlank
	private String groupBy = Labels.ALERTNAME;

	private List<MatcherRow> matchers = new ArrayList<>();

	public static RuleForm from(HandlingRule rule) {
		RuleForm form = new RuleForm();
		form.id = rule.id();
		form.name = rule.name();
		form.description = rule.description();
		form.priority = rule.priority();
		form.enabled = rule.enabled();
		form.sticky = rule.sticky();
		form.groupBy = String.join(", ", rule.groupBy());
		form.matchers = new ArrayList<>(rule.matchers()
			.stream()
			.map(m -> new MatcherRow(m.label(), m.op().symbol(), m.value()))
			.toList());
		return form;
	}

	public static RuleForm empty() {
		RuleForm form = new RuleForm();
		form.matchers.add(new MatcherRow(Labels.ALERTNAME, MatchOp.EQUAL.symbol(), ""));
		return form;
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

	public List<String> groupByList() {
		return Labels.parseList(this.groupBy);
	}

	public HandlingRule toRule(String user) {
		return new HandlingRule(this.id, this.name.trim(), blankToNull(this.description), this.priority, this.enabled,
				toMatchers(), groupByList(), this.sticky, null, null, user);
	}

	public boolean isNew() {
		return this.id == null;
	}

	private static String blankToNull(String value) {
		return (value == null || value.isBlank()) ? null : value.trim();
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

	public String getDescription() {
		return this.description;
	}

	public void setDescription(String description) {
		this.description = description;
	}

	public Integer getPriority() {
		return this.priority;
	}

	public void setPriority(Integer priority) {
		this.priority = priority;
	}

	public boolean isEnabled() {
		return this.enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public boolean isSticky() {
		return this.sticky;
	}

	public void setSticky(boolean sticky) {
		this.sticky = sticky;
	}

	public String getGroupBy() {
		return this.groupBy;
	}

	public void setGroupBy(String groupBy) {
		this.groupBy = groupBy;
	}

	public List<MatcherRow> getMatchers() {
		return this.matchers;
	}

	public void setMatchers(List<MatcherRow> matchers) {
		this.matchers = matchers;
	}

	public static class MatcherRow {

		private String label;

		private String op = MatchOp.EQUAL.symbol();

		private String value;

		public MatcherRow() {
		}

		public MatcherRow(String label, String op, String value) {
			this.label = label;
			this.op = op;
			this.value = value;
		}

		public String getLabel() {
			return this.label;
		}

		public void setLabel(String label) {
			this.label = label;
		}

		public String getOp() {
			return this.op;
		}

		public void setOp(String op) {
			this.op = op;
		}

		public String getValue() {
			return this.value;
		}

		public void setValue(String value) {
			this.value = value;
		}

	}

}
