package dev.alertops.aggregate;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.alertops.alert.AlertOccurrence;
import dev.alertops.alert.AlertRepository;
import dev.alertops.silence.Silence;
import dev.alertops.silence.SilenceService;
import dev.alertops.support.Sql;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Counts firing episodes per group of label values within a time window. This answers
 * "how often did this alert fire per 24h for namespace X / container Y".
 */
@Service
public class AggregationService {

	private static final int MAX_GROUPS = 500;

	private static final int MAX_OCCURRENCES = 500;

	private final JdbcClient jdbc;

	private final AlertRepository alerts;

	private final SilenceService silences;

	private final Clock clock;

	public AggregationService(JdbcClient jdbc, AlertRepository alerts, SilenceService silences, Clock clock) {
		this.jdbc = jdbc;
		this.alerts = alerts;
		this.silences = silences;
		this.clock = clock;
	}

	public AggregationResult aggregate(AggregationQuery query) {
		Instant to = this.clock.instant();
		Instant from = to.minus(query.window().duration());
		Map<String, Object> params = baseParams(query, from, to);
		String keys = groupKeyColumns(query, params);
		String ordinals = ordinals(query.groupBy().size());
		String where = " where o.starts_at >= :from and o.starts_at < :to" + query.scope().sqlCondition()
				+ query.filter().sqlCondition(params);

		Map<List<String>, AggregationGroup.Builder> groups = new LinkedHashMap<>();
		this.jdbc.sql("select " + keys + """
				, count(*) as fire_count,
				  count(*) filter (where o.state = 'FIRING') as firing_now,
				  count(*) filter (where o.state = 'AWAITING_MANUAL_RESOLVE') as awaiting,
				  min(o.starts_at) as first_fired,
				  max(o.starts_at) as last_fired
				  from alert_occurrence o
				""" + where + " group by " + ordinals + " order by fire_count desc, last_fired desc limit " + MAX_GROUPS)
			.params(params)
			.query((rs, i) -> {
				List<String> key = new ArrayList<>(query.groupBy().size());
				for (int k = 0; k < query.groupBy().size(); k++) {
					key.add(rs.getString("g" + k));
				}
				groups.put(key,
						new AggregationGroup.Builder(key, rs.getLong("fire_count"), rs.getLong("firing_now"),
								rs.getLong("awaiting"), Sql.instant(rs, "first_fired"),
								Sql.instant(rs, "last_fired"), query.window().buckets()));
				return null;
			})
			.list();

		Duration bucket = query.window().bucketSize();
		params.put("bucket", bucket.toSeconds() + " seconds");
		this.jdbc.sql("select " + keys + """
				, date_bin(cast(:bucket as interval), o.starts_at, :from) as bucket, count(*) as n
				  from alert_occurrence o
				""" + where + " group by " + ordinals + ", " + (query.groupBy().size() + 1))
			.params(params)
			.query((rs, i) -> {
				List<String> key = new ArrayList<>(query.groupBy().size());
				for (int k = 0; k < query.groupBy().size(); k++) {
					key.add(rs.getString("g" + k));
				}
				AggregationGroup.Builder group = groups.get(key);
				if (group != null) {
					long offset = Duration.between(from, Sql.instant(rs, "bucket")).toSeconds();
					group.addToBucket((int) (offset / bucket.toSeconds()), rs.getLong("n"));
				}
				return null;
			})
			.list();

		// Silences are evaluated now, independent of the window: is the group muted at the moment?
		List<Silence.Compiled> activeSilences = this.silences.active();
		List<AggregationGroup> result = groups.values()
			.stream()
			.map(b -> b.build(query, from, bucket, drillUrl(query, b.key()), activeSilences))
			.toList();
		long totalFires = result.stream().mapToLong(AggregationGroup::fireCount).sum();
		return new AggregationResult(query, from, to, result, totalFires, groups.size() >= MAX_GROUPS);
	}

	/**
	 * Occurrences of one group (identified by its label values) within the window.
	 */
	public List<AlertOccurrence> occurrences(AggregationQuery query, Map<String, String> labelValues) {
		Instant to = this.clock.instant();
		Instant from = to.minus(query.window().duration());
		Map<String, Object> params = baseParams(query, from, to);
		StringBuilder sql = new StringBuilder(AlertRepository.SELECT_SQL)
			.append(" where o.starts_at >= :from and o.starts_at < :to")
			.append(query.scope().sqlCondition())
			.append(query.filter().sqlCondition(params));
		int i = 0;
		for (String label : query.groupBy()) {
			if (labelValues.containsKey(label)) {
				sql.append(" and coalesce(o.labels ->> :k").append(i).append(", '') = :v").append(i);
				params.put("k" + i, label);
				params.put("v" + i, labelValues.get(label));
				i++;
			}
		}
		sql.append(" order by o.starts_at desc limit ").append(MAX_OCCURRENCES);
		return this.jdbc.sql(sql.toString()).params(params).query(this.alerts.rowMapper()).list();
	}

	public static String drillUrl(AggregationQuery query, List<String> key) {
		StringBuilder url = new StringBuilder("/aggregations/group");
		url.append("?rule=").append(encode(query.scope().key()));
		url.append("&window=").append(encode(query.window().key()));
		url.append("&groupBy=").append(encode(String.join(",", query.groupBy())));
		for (int i = 0; i < query.groupBy().size(); i++) {
			url.append("&").append(encode("l." + query.groupBy().get(i))).append("=").append(encode(key.get(i)));
		}
		String filter = query.filter().queryString();
		if (!filter.isEmpty()) {
			url.append("&").append(filter);
		}
		return url.toString();
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	private Map<String, Object> baseParams(AggregationQuery query, Instant from, Instant to) {
		Map<String, Object> params = new HashMap<>();
		params.put("from", Sql.ts(from));
		params.put("to", Sql.ts(to));
		if (query.scope().kind() == RuleScope.Kind.RULE) {
			params.put("ruleId", query.scope().ruleId());
		}
		return params;
	}

	/** Label names are bound as parameters (and validated), never concatenated. */
	private String groupKeyColumns(AggregationQuery query, Map<String, Object> params) {
		List<String> columns = new ArrayList<>();
		for (int i = 0; i < query.groupBy().size(); i++) {
			params.put("g" + i + "name", query.groupBy().get(i));
			columns.add("coalesce(o.labels ->> :g" + i + "name, '') as g" + i);
		}
		return String.join(", ", columns);
	}

	private static String ordinals(int count) {
		List<String> ordinals = new ArrayList<>();
		for (int i = 1; i <= count; i++) {
			ordinals.add(String.valueOf(i));
		}
		return String.join(", ", ordinals);
	}

	public record AggregationResult(AggregationQuery query, Instant from, Instant to, List<AggregationGroup> groups,
			long totalFires, boolean truncated) {
	}

}
