package dev.alertops.alert;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.alertops.support.Json;
import dev.alertops.support.Sql;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AlertRepository {

	public static final String SELECT_SQL = """
			select o.*, r.name as rule_name
			  from alert_occurrence o
			  left join handling_rule r on r.id = o.rule_id
			""";

	private final JdbcClient jdbc;

	private final Json json;

	private final RowMapper<AlertOccurrence> rowMapper = this::mapRow;

	public AlertRepository(JdbcClient jdbc, Json json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	public RowMapper<AlertOccurrence> rowMapper() {
		return this.rowMapper;
	}

	/**
	 * Records a firing input event. A repeated event for the same episode only
	 * bumps the event counters; the state of an existing occurrence is never
	 * changed (e.g. an operator may already have resolved it).
	 */
	public UpsertResult upsertFiring(OccurrenceUpsert u) {
		return upsert(u, params(u), """
				insert into alert_occurrence (fingerprint, alertname, labels, annotations, generator_url, starts_at,
				                              first_received_at, last_received_at, event_count, state, rule_id, sticky)
				values (:fingerprint, :alertname, cast(:labels as jsonb), cast(:annotations as jsonb), :generatorUrl,
				        :startsAt, :receivedAt, :receivedAt, 1, 'FIRING', :ruleId, :sticky)
				on conflict (fingerprint, starts_at) do update
				   set labels           = excluded.labels,
				       annotations      = excluded.annotations,
				       generator_url    = excluded.generator_url,
				       last_received_at = greatest(alert_occurrence.last_received_at, excluded.last_received_at),
				       event_count     = alert_occurrence.event_count + 1,
				       rule_id          = excluded.rule_id,
				       sticky           = excluded.sticky
				returning id, state
				""");
	}

	/**
	 * Records a resolved input event. A firing occurrence moves to {@code RESOLVED}, or
	 * to {@code AWAITING_MANUAL_RESOLVE} when the matching rule is sticky. If the firing
	 * event was never seen, the occurrence is created directly in that state.
	 */
	public UpsertResult upsertResolved(OccurrenceUpsert u) {
		AlertState target = u.rule().sticky() ? AlertState.AWAITING_MANUAL_RESOLVE : AlertState.RESOLVED;
		Map<String, Object> params = params(u);
		params.put("state", target.name());
		params.put("endsAt", Sql.ts((u.endsAt() != null) ? u.endsAt() : u.receivedAt()));
		return upsert(u, params, """
				insert into alert_occurrence (fingerprint, alertname, labels, annotations, generator_url, starts_at,
				                              ends_at, first_received_at, last_received_at, event_count, state,
				                              rule_id, sticky, resolved_upstream_at)
				values (:fingerprint, :alertname, cast(:labels as jsonb), cast(:annotations as jsonb), :generatorUrl,
				        :startsAt, :endsAt, :receivedAt, :receivedAt, 1, :state, :ruleId, :sticky, :receivedAt)
				on conflict (fingerprint, starts_at) do update
				   set ends_at              = excluded.ends_at,
				       annotations          = excluded.annotations,
				       last_received_at     = greatest(alert_occurrence.last_received_at, excluded.last_received_at),
				       event_count         = alert_occurrence.event_count + 1,
				       rule_id              = excluded.rule_id,
				       sticky               = excluded.sticky,
				       resolved_upstream_at = coalesce(alert_occurrence.resolved_upstream_at,
				                                       excluded.resolved_upstream_at),
				       state = case when alert_occurrence.state = 'FIRING' then excluded.state
				                    else alert_occurrence.state end
				returning id, state
				""");
	}

	/**
	 * Runs an insert-or-update of {@code alert_occurrence} returning {@code id, state} and
	 * reports the state before it, so callers can tell a new occurrence and a state change
	 * from a repeated event. The existing row is locked first (waiting for concurrent
	 * webhook calls), so its latest committed state is seen. Two concurrent calls for a new
	 * occurrence may both report it as created.
	 */
	private UpsertResult upsert(OccurrenceUpsert u, Map<String, Object> params, String upsertSql) {
		AlertState previous = this.jdbc
			.sql("select state from alert_occurrence where fingerprint = :fingerprint and starts_at = :startsAt"
					+ " for update")
			.params(params)
			.query((rs, i) -> AlertState.valueOf(rs.getString("state")))
			.optional()
			.orElse(null);
		return this.jdbc.sql(upsertSql)
			.params(params)
			.query((rs, i) -> new UpsertResult(rs.getLong("id"), previous, AlertState.valueOf(rs.getString("state"))))
			.single();
	}

	/**
	 * Outcome of merging an input event into an occurrence.
	 *
	 * @param previous the state before, or {@code null} if the occurrence was created
	 */
	public record UpsertResult(long id, AlertState previous, AlertState state) {

		public boolean created() {
			return this.previous == null;
		}

		public boolean changed() {
			return this.previous != this.state;
		}

	}

	public void insertEvent(long occurrenceId, Long inputEventId, Instant at, AlertEvent.Type type, String actor,
			String detail) {
		this.jdbc.sql("""
				insert into alert_event (occurrence_id, input_event_id, occurred_at, event_type, actor, detail)
				values (:occurrenceId, :inputEventId, :at, :type, :actor, :detail)
				""")
			.param("occurrenceId", occurrenceId)
			.param("inputEventId", inputEventId, Types.BIGINT)
			.param("at", Sql.ts(at))
			.param("type", type.name())
			.param("actor", actor, Types.VARCHAR)
			.param("detail", detail, Types.VARCHAR)
			.update();
	}

	public Optional<AlertOccurrence> findById(long id) {
		return this.jdbc.sql(SELECT_SQL + " where o.id = :id").param("id", id).query(this.rowMapper).optional();
	}

	public List<AlertOccurrence> findByState(AlertState state, int limit) {
		return findByState(state, LabelFilter.NONE, limit);
	}

	public List<AlertOccurrence> findByState(AlertState state, LabelFilter filter, int limit) {
		Map<String, Object> params = new HashMap<>();
		params.put("state", state.name());
		params.put("limit", limit);
		String where = " where o.state = :state" + filter.sqlCondition(params);
		return this.jdbc.sql(SELECT_SQL + where + " order by o.starts_at desc limit :limit")
			.params(params)
			.query(this.rowMapper)
			.list();
	}

	public Map<AlertState, Long> countByState(Collection<AlertState> states, LabelFilter filter) {
		Map<AlertState, Long> counts = new HashMap<>();
		states.forEach(s -> counts.put(s, 0L));
		Map<String, Object> params = new HashMap<>();
		params.put("states", states.stream().map(Enum::name).toList());
		String where = " where o.state in (:states)" + filter.sqlCondition(params);
		this.jdbc.sql("select o.state, count(*) as n from alert_occurrence o" + where + " group by o.state")
			.params(params)
			.query((rs, i) -> counts.put(AlertState.valueOf(rs.getString("state")), rs.getLong("n")))
			.list();
		return counts;
	}

	public long countStartedSince(Instant since, LabelFilter filter) {
		Map<String, Object> params = new HashMap<>();
		params.put("since", Sql.ts(since));
		String where = " where o.starts_at >= :since" + filter.sqlCondition(params);
		return this.jdbc.sql("select count(*) from alert_occurrence o" + where).params(params).query(Long.class).single();
	}

	/**
	 * Distinct values of one label among open occurrences and those that started since the
	 * given instant, restricted to the access scope, for filter dropdowns.
	 */
	public List<String> distinctLabelValues(String label, Instant since, AccessScope scope, int limit) {
		Map<String, Object> params = new HashMap<>();
		params.put("label", label);
		params.put("since", Sql.ts(since));
		params.put("limit", limit);
		return this.jdbc.sql("""
				select distinct o.labels ->> :label as v
				  from alert_occurrence o
				 where o.labels ->> :label is not null
				   and (o.starts_at >= :since or o.state in ('FIRING', 'AWAITING_MANUAL_RESOLVE'))
				""" + scope.sqlCondition(params) + " order by v limit :limit")
			.params(params)
			.query(String.class)
			.list();
	}

	public List<AlertEvent> findEvents(long occurrenceId) {
		return this.jdbc.sql("select * from alert_event where occurrence_id = :id order by occurred_at, id")
			.param("id", occurrenceId)
			.query((rs, i) -> new AlertEvent(rs.getLong("id"), rs.getLong("occurrence_id"),
					Sql.nullableLong(rs, "input_event_id"), Sql.instant(rs, "occurred_at"),
					AlertEvent.Type.valueOf(rs.getString("event_type")), rs.getString("actor"),
					rs.getString("detail")))
			.list();
	}

	/** Previous / later episodes of the same alert (same fingerprint). */
	public List<AlertOccurrence> findByFingerprint(String fingerprint, int limit) {
		return this.jdbc.sql(SELECT_SQL + " where o.fingerprint = :fp order by o.starts_at desc limit :limit")
			.param("fp", fingerprint)
			.param("limit", limit)
			.query(this.rowMapper)
			.list();
	}

	public boolean resolveManually(long id, String user, String comment, Instant now) {
		return this.jdbc.sql("""
				update alert_occurrence
				   set state = 'MANUALLY_RESOLVED', resolved_by = :user, resolved_at = :now,
				       resolve_comment = :comment, ends_at = coalesce(ends_at, :now)
				 where id = :id
				   and (state = 'AWAITING_MANUAL_RESOLVE' or (state = 'FIRING' and sticky))
				""")
			.param("id", id)
			.param("user", user)
			.param("now", Sql.ts(now))
			.param("comment", comment, Types.VARCHAR)
			.update() == 1;
	}

	/**
	 * Labels of occurrences within the access scope that started since the given instant,
	 * for rule previews and re-application.
	 */
	public List<LabelSample> findLabelsSince(Instant since, AccessScope scope, int limit) {
		Map<String, Object> params = new HashMap<>();
		params.put("since", Sql.ts(since));
		params.put("limit", limit);
		return this.jdbc.sql("select o.id, o.alertname, o.labels, o.rule_id, o.state from alert_occurrence o"
				+ " where o.starts_at >= :since" + scope.sqlCondition(params) + " order by o.starts_at desc limit :limit")
			.params(params)
			.query((rs, i) -> new LabelSample(rs.getLong("id"), rs.getString("alertname"),
					this.json.readStringMap(rs.getString("labels")), Sql.nullableLong(rs, "rule_id"),
					AlertState.valueOf(rs.getString("state"))))
			.list();
	}

	public void reassignRule(long id, Long ruleId, boolean sticky) {
		this.jdbc.sql("""
				update alert_occurrence
				   set rule_id = :ruleId,
				       sticky = case when state = 'FIRING' then :sticky else sticky end
				 where id = :id
				""").param("id", id).param("ruleId", ruleId, Types.BIGINT).param("sticky", sticky).update();
	}

	public int deleteClosedEndedBefore(Instant cutoff) {
		return this.jdbc.sql("""
				delete from alert_occurrence
				 where state in ('RESOLVED', 'MANUALLY_RESOLVED') and coalesce(resolved_at, ends_at) < :cutoff
				""").param("cutoff", Sql.ts(cutoff)).update();
	}

	private Map<String, Object> params(OccurrenceUpsert u) {
		Map<String, Object> params = new HashMap<>();
		params.put("fingerprint", u.fingerprint());
		params.put("alertname", u.alertname());
		params.put("labels", this.json.write(u.labels()));
		params.put("annotations", this.json.write(u.annotations()));
		params.put("generatorUrl", u.generatorUrl());
		params.put("startsAt", Sql.ts(u.startsAt()));
		params.put("receivedAt", Sql.ts(u.receivedAt()));
		params.put("ruleId", new SqlParameterValue(Types.BIGINT, u.rule().ruleId()));
		params.put("sticky", u.rule().sticky());
		return params;
	}

	private AlertOccurrence mapRow(ResultSet rs, int rowNum) throws SQLException {
		return new AlertOccurrence(rs.getLong("id"), rs.getString("fingerprint"), rs.getString("alertname"),
				this.json.readStringMap(rs.getString("labels")), this.json.readStringMap(rs.getString("annotations")),
				rs.getString("generator_url"), Sql.instant(rs, "starts_at"), Sql.instant(rs, "ends_at"),
				Sql.instant(rs, "first_received_at"), Sql.instant(rs, "last_received_at"), rs.getInt("event_count"),
				AlertState.valueOf(rs.getString("state")), Sql.nullableLong(rs, "rule_id"), rs.getString("rule_name"),
				rs.getBoolean("sticky"), Sql.instant(rs, "resolved_upstream_at"), rs.getString("resolved_by"),
				Sql.instant(rs, "resolved_at"), rs.getString("resolve_comment"));
	}

	public record LabelSample(long id, String alertname, Map<String, String> labels, Long ruleId, AlertState state) {
	}

}
