package dev.alertops.alert;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import dev.alertops.matcher.MatchOp;
import dev.alertops.matcher.Matcher;
import dev.alertops.support.Labels;

/**
 * Narrows alert lists by labels: dedicated cluster/namespace values plus free-form
 * Alertmanager-style matchers such as {@code severity="critical", pod=~"api-.*"}.
 * Invalid matchers are reported in {@link #errors()} and otherwise ignored.
 *
 * @param cluster exact value of the {@code cluster} label, or {@code null}
 * @param namespace exact value of the {@code namespace} label, or {@code null}
 * @param text the raw free-form filter as entered, or {@code null}
 * @param matchers the valid matchers parsed from {@code text}
 * @param errors one message per item of {@code text} that could not be used
 * @param scope the user's access scope, always applied in {@link #sqlCondition} but not part
 * of the user-visible filter
 */
public record LabelFilter(String cluster, String namespace, String text, List<Matcher> matchers,
		List<String> errors, AccessScope scope) {

	public static final String CLUSTER = "cluster";

	public static final String NAMESPACE = "namespace";

	public static final LabelFilter NONE = new LabelFilter(null, null, null, List.of(), List.of(),
			AccessScope.UNRESTRICTED);

	private static final Pattern ITEM = Pattern
		.compile("\\s*([^=!~\\s]+)\\s*(=~|!~|!=|=)\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|[^\"]*?)\\s*");

	public LabelFilter {
		scope = (scope != null) ? scope : AccessScope.UNRESTRICTED;
	}

	public static LabelFilter of(String cluster, String namespace, String text) {
		String c = blankToNull(cluster);
		String n = blankToNull(namespace);
		String t = blankToNull(text);
		List<Matcher> matchers = new ArrayList<>();
		List<String> errors = new ArrayList<>();
		if (t != null) {
			parse(t, matchers, errors);
		}
		return new LabelFilter(c, n, t, List.copyOf(matchers), List.copyOf(errors), AccessScope.UNRESTRICTED);
	}

	/** This filter restricted to what the given access scope allows. */
	public LabelFilter within(AccessScope accessScope) {
		return new LabelFilter(this.cluster, this.namespace, this.text, this.matchers, this.errors, accessScope);
	}

	/**
	 * All user-chosen matchers: cluster and namespace (when set) followed by the parsed
	 * ones. The access scope is not included.
	 */
	public List<Matcher> allMatchers() {
		List<Matcher> all = new ArrayList<>();
		if (this.cluster != null) {
			all.add(new Matcher(CLUSTER, MatchOp.EQUAL, this.cluster));
		}
		if (this.namespace != null) {
			all.add(new Matcher(NAMESPACE, MatchOp.EQUAL, this.namespace));
		}
		all.addAll(this.matchers);
		return all;
	}

	/** Whether the user chose no filter (the access scope does not count). */
	public boolean isEmpty() {
		return allMatchers().isEmpty();
	}

	/**
	 * SQL conditions on {@code alert_occurrence o}, each starting with {@code " and "}.
	 * Label names and values are bound as parameters ({@code :fk<i>} / {@code :fv<i>}).
	 * A missing label counts as the empty string and regular expressions are anchored,
	 * as in Alertmanager. The access scope's conditions are appended.
	 */
	public String sqlCondition(Map<String, Object> params) {
		StringBuilder sql = new StringBuilder();
		List<Matcher> all = allMatchers();
		for (int i = 0; i < all.size(); i++) {
			Matcher m = all.get(i);
			String operator = switch (m.op()) {
				case EQUAL -> "=";
				case NOT_EQUAL -> "<>";
				case REGEX -> "~";
				case NOT_REGEX -> "!~";
			};
			sql.append(" and coalesce(o.labels ->> :fk").append(i).append(", '') ").append(operator).append(" :fv").append(i);
			params.put("fk" + i, m.label());
			params.put("fv" + i, m.op().isRegex() ? "^(?:" + m.value() + ")$" : m.value());
		}
		sql.append(this.scope.sqlCondition(params));
		return sql.toString();
	}

	/** URL query parameters for this filter (without leading {@code ?} or {@code &}), possibly empty. */
	public String queryString() {
		List<String> parts = new ArrayList<>();
		if (this.cluster != null) {
			parts.add("cluster=" + encode(this.cluster));
		}
		if (this.namespace != null) {
			parts.add("namespace=" + encode(this.namespace));
		}
		if (this.text != null) {
			parts.add("filter=" + encode(this.text));
		}
		return String.join("&", parts);
	}

	private static void parse(String text, List<Matcher> matchers, List<String> errors) {
		String body = text.strip();
		if (body.startsWith("{") && body.endsWith("}")) {
			body = body.substring(1, body.length() - 1);
		}
		for (String item : splitOutsideQuotes(body)) {
			if (item.isBlank()) {
				continue;
			}
			java.util.regex.Matcher m = ITEM.matcher(item);
			if (!m.matches()) {
				errors.add("Cannot parse '" + item.strip() + "' (expected label=\"value\", !=, =~ or !~)");
				continue;
			}
			String label = m.group(1);
			if (!Labels.isValidName(label)) {
				errors.add("Invalid label name '" + label + "'");
				continue;
			}
			Matcher matcher = new Matcher(label, MatchOp.fromSymbol(m.group(2)), unquote(m.group(3)));
			try {
				matcher.compile();
			}
			catch (PatternSyntaxException ex) {
				errors.add("Invalid regular expression for '" + label + "': " + ex.getDescription());
				continue;
			}
			matchers.add(matcher);
		}
	}

	private static List<String> splitOutsideQuotes(String value) {
		List<String> items = new ArrayList<>();
		StringBuilder current = new StringBuilder();
		boolean quoted = false;
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (quoted && c == '\\' && i + 1 < value.length()) {
				current.append(c).append(value.charAt(++i));
				continue;
			}
			if (c == '"') {
				quoted = !quoted;
			}
			if (c == ',' && !quoted) {
				items.add(current.toString());
				current.setLength(0);
			}
			else {
				current.append(c);
			}
		}
		items.add(current.toString());
		return items;
	}

	private static String unquote(String value) {
		if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
			StringBuilder result = new StringBuilder();
			for (int i = 1; i < value.length() - 1; i++) {
				char c = value.charAt(i);
				if (c == '\\' && i + 1 < value.length() - 1) {
					result.append(value.charAt(++i));
				}
				else {
					result.append(c);
				}
			}
			return result.toString();
		}
		return value;
	}

	private static String blankToNull(String value) {
		return (value == null || value.isBlank()) ? null : value.strip();
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

}
