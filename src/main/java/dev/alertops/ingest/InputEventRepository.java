package dev.alertops.ingest;

import java.sql.Types;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.alertops.alert.AccessScope;
import dev.alertops.support.Sql;

import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InputEventRepository {

	private final JdbcClient jdbc;

	public InputEventRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long insert(AlertmanagerPayload payload, String rawJson, Instant receivedAt) {
		return this.jdbc.sql("""
				insert into input_event (received_at, receiver, status, group_key, alert_count, payload)
				values (:receivedAt, :receiver, :status, :groupKey, :alertCount, cast(:payload as jsonb))
				returning id
				""")
			.param("receivedAt", Sql.ts(receivedAt))
			.param("receiver", payload.receiver(), Types.VARCHAR)
			.param("status", payload.status(), Types.VARCHAR)
			.param("groupKey", payload.groupKey(), Types.VARCHAR)
			.param("alertCount", payload.alerts().size())
			.param("payload", rawJson)
			.query(Long.class)
			.single();
	}

	/**
	 * Newest input events first, keyset-paginated by id. With a restricted access scope only
	 * events whose alerts are all within the scope are returned, so no payload reveals
	 * other clusters or namespaces.
	 */
	public List<InputEventSummary> findPage(Long beforeId, AccessScope scope, int limit) {
		Map<String, Object> params = new HashMap<>();
		params.put("before", new SqlParameterValue(Types.BIGINT, beforeId));
		params.put("limit", limit);
		return this.jdbc.sql("""
				select n.id, n.received_at, n.receiver, n.status, n.group_key, n.alert_count,
				       (select string_agg(distinct a -> 'labels' ->> 'alertname', ', ')
				          from jsonb_array_elements(n.payload -> 'alerts') a) as alertnames
				  from input_event n
				 where (cast(:before as bigint) is null or n.id < :before)
				""" + scopeCondition(scope, params) + " order by n.id desc limit :limit")
			.params(params)
			.query((rs, i) -> new InputEventSummary(rs.getLong("id"), Sql.instant(rs, "received_at"),
					rs.getString("receiver"), rs.getString("status"), rs.getString("group_key"),
					rs.getInt("alert_count"), rs.getString("alertnames")))
			.list();
	}

	public Optional<String> findPayload(long id, AccessScope scope) {
		Map<String, Object> params = new HashMap<>();
		params.put("id", id);
		return this.jdbc.sql("select n.payload::text from input_event n where n.id = :id" + scopeCondition(scope, params))
			.params(params)
			.query(String.class)
			.optional();
	}

	/** Excludes events containing any alert outside the scope; empty when unrestricted. */
	private static String scopeCondition(AccessScope scope, Map<String, Object> params) {
		if (!scope.isRestricted()) {
			return "";
		}
		return " and not exists (select 1 from jsonb_array_elements(n.payload -> 'alerts') a where not (true"
				+ scope.sqlCondition("(a -> 'labels')", params) + "))";
	}

	public int deleteReceivedBefore(Instant cutoff) {
		return this.jdbc.sql("delete from input_event where received_at < :cutoff")
			.param("cutoff", Sql.ts(cutoff))
			.update();
	}

	public record InputEventSummary(long id, Instant receivedAt, String receiver, String status, String groupKey,
			int alertCount, String alertnames) {
	}

}
