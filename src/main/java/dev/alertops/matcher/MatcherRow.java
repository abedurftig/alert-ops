package dev.alertops.matcher;

/**
 * One matcher row of a form (bound as {@code matchers[i].label/op/value}).
 */
public class MatcherRow {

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
