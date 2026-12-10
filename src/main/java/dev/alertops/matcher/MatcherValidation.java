package dev.alertops.rule;

import java.util.List;
import java.util.regex.PatternSyntaxException;

import dev.alertops.support.Labels;

import org.springframework.validation.Errors;

/**
 * Validates matcher rows of a form (bound as {@code matchers[i].label/op/value}): label
 * names, operators and regex syntax. Rows without a label are ignored.
 */
public final class MatcherValidation {

	private MatcherValidation() {
	}

	public static void validate(List<RuleForm.MatcherRow> rows, Errors errors) {
		for (int i = 0; i < rows.size(); i++) {
			RuleForm.MatcherRow row = rows.get(i);
			if (row == null || row.getLabel() == null || row.getLabel().isBlank()) {
				continue;
			}
			String field = "matchers[" + i + "]";
			String prefix = "Matcher on '" + row.getLabel().trim() + "': ";
			if (!Labels.isValidName(row.getLabel().trim())) {
				errors.rejectValue(field + ".label", "invalid", prefix + "invalid label name");
			}
			MatchOp op;
			try {
				op = MatchOp.fromSymbol(row.getOp());
			}
			catch (IllegalArgumentException ex) {
				errors.rejectValue(field + ".op", "invalid", prefix + "invalid operator");
				continue;
			}
			if (op.isRegex()) {
				try {
					new Matcher(row.getLabel(), op, row.getValue()).compile();
				}
				catch (PatternSyntaxException ex) {
					errors.rejectValue(field + ".value", "invalid", prefix + "invalid regex (" + ex.getDescription() + ")");
				}
			}
		}
	}

}
