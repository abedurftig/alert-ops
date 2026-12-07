package dev.alertops.ingest;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import dev.alertops.support.Sql;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationRepository {

	private final JdbcClient jdbc;

	public NotificationRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long insert(AlertmanagerPayload payload, String rawJson, Instant receivedAt) {
		return this.jdbc.sql("""
				insert into notification (received_at, receiver, status, group_key, alert_count, payload)
				values (:receivedAt, :receiver, :status, :groupKey, :alertCount, cast(:payload as jsonb))
				returning id
				""")
			.param("receivedAt", Sql.ts(receivedAt))
			.param("receiver", payload.receiver(), java.sql.Types.VARCHAR)
			.param("status", payload.status(), java.sql.Types.VARCHAR)
			.param("groupKey", payload.groupKey(), java.sql.Types.VARCHAR)
			.param("alertCount", payload.alerts().size())
			.param("payload", rawJson)
			.query(Long.class)
			.single();
	}

	/**
	 * Newest notifications first, keyset-paginated by id.
	 */
	public List<NotificationSummary> findPage(Long beforeId, int limit) {
		return this.jdbc.sql("""
				select n.id, n.received_at, n.receiver, n.status, n.group_key, n.alert_count,
				       (select string_agg(distinct a -> 'labels' ->> 'alertname', ', ')
				          from jsonb_array_elements(n.payload -> 'alerts') a) as alertnames
				  from notification n
				 where (cast(:before as bigint) is null or n.id < :before)
				 order by n.id desc
				 limit :limit
				""")
			.param("before", beforeId, java.sql.Types.BIGINT)
			.param("limit", limit)
			.query((rs, i) -> new NotificationSummary(rs.getLong("id"), Sql.instant(rs, "received_at"),
					rs.getString("receiver"), rs.getString("status"), rs.getString("group_key"),
					rs.getInt("alert_count"), rs.getString("alertnames")))
			.list();
	}

	public Optional<String> findPayload(long id) {
		return this.jdbc.sql("select payload::text from notification where id = :id")
			.param("id", id)
			.query(String.class)
			.optional();
	}

	public int deleteReceivedBefore(Instant cutoff) {
		return this.jdbc.sql("delete from notification where received_at < :cutoff")
			.param("cutoff", Sql.ts(cutoff))
			.update();
	}

	public record NotificationSummary(long id, Instant receivedAt, String receiver, String status, String groupKey,
			int alertCount, String alertnames) {
	}

}
