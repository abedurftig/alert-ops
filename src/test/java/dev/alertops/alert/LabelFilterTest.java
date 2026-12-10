package dev.alertops.alert;

import java.util.HashMap;
import java.util.Map;

import dev.alertops.matcher.MatchOp;
import dev.alertops.matcher.Matcher;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LabelFilterTest {

	@Test
	void blankInputIsNoFilter() {
		LabelFilter filter = LabelFilter.of(" ", "", null);
		assertThat(filter.isEmpty()).isTrue();
		assertThat(filter.errors()).isEmpty();
		assertThat(filter.queryString()).isEmpty();
		assertThat(filter.sqlCondition(new HashMap<>())).isEmpty();
	}

	@Test
	void parsesAllOperatorsQuotedAndBareValues() {
		LabelFilter filter = LabelFilter.of(null, null,
				"{severity=\"critical\", pod =~ \"api-.*\", team!=core, instance!~\"node-[0-9]+\"}");
		assertThat(filter.errors()).isEmpty();
		assertThat(filter.matchers()).containsExactly(new Matcher("severity", MatchOp.EQUAL, "critical"),
				new Matcher("pod", MatchOp.REGEX, "api-.*"), new Matcher("team", MatchOp.NOT_EQUAL, "core"),
				new Matcher("instance", MatchOp.NOT_REGEX, "node-[0-9]+"));
	}

	@Test
	void commasAndEscapedQuotesInsideQuotedValues() {
		LabelFilter filter = LabelFilter.of(null, null, "summary=\"a, \\\"b\\\"\", x=~\"(a|b),c\"");
		assertThat(filter.errors()).isEmpty();
		assertThat(filter.matchers()).containsExactly(new Matcher("summary", MatchOp.EQUAL, "a, \"b\""),
				new Matcher("x", MatchOp.REGEX, "(a|b),c"));
	}

	@Test
	void invalidItemsAreReportedAndSkipped() {
		LabelFilter filter = LabelFilter.of(null, null, "foo, 1bad=\"x\", pod=~\"(\", severity=\"critical\"");
		assertThat(filter.errors()).hasSize(3);
		assertThat(filter.errors().get(0)).contains("Cannot parse 'foo'");
		assertThat(filter.errors().get(1)).contains("Invalid label name '1bad'");
		assertThat(filter.errors().get(2)).contains("Invalid regular expression for 'pod'");
		assertThat(filter.matchers()).containsExactly(new Matcher("severity", MatchOp.EQUAL, "critical"));
	}

	@Test
	void clusterAndNamespaceComeFirst() {
		LabelFilter filter = LabelFilter.of(" prod-eu ", "payments", "severity=critical");
		assertThat(filter.allMatchers()).containsExactly(new Matcher("cluster", MatchOp.EQUAL, "prod-eu"),
				new Matcher("namespace", MatchOp.EQUAL, "payments"),
				new Matcher("severity", MatchOp.EQUAL, "critical"));
	}

	@Test
	void sqlBindsNamesAndAnchoredRegexes() {
		Map<String, Object> params = new HashMap<>();
		String sql = LabelFilter.of("prod", null, "pod=~\"api-.*\", team!=core").sqlCondition(params);
		assertThat(sql).isEqualTo(" and coalesce(o.labels ->> :fk0, '') = :fv0"
				+ " and coalesce(o.labels ->> :fk1, '') ~ :fv1" + " and coalesce(o.labels ->> :fk2, '') <> :fv2");
		assertThat(params).containsEntry("fk0", "cluster")
			.containsEntry("fv0", "prod")
			.containsEntry("fk1", "pod")
			.containsEntry("fv1", "^(?:api-.*)$")
			.containsEntry("fk2", "team")
			.containsEntry("fv2", "core");
	}

	@Test
	void queryStringIsEncoded() {
		assertThat(LabelFilter.of("prod eu", null, "pod=~\"a&b\"").queryString())
			.isEqualTo("cluster=prod+eu&filter=pod%3D%7E%22a%26b%22");
	}

}
