package dev.alertops.notify;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.alertops.alert.AccessScope;
import dev.alertops.support.Json;
import dev.alertops.support.Sql;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DeliveryRepository {

	private static final String SELECT_SQL = """
			select d.*, n.name as notification_name, o.alertname, o.labels
			  from notification_delivery d
			  join notification n on n.id = d.notification_id
			  join alert_occurrence o on o.id = d.occurrence_id
			""";

	private final JdbcClient jdbc;

	private final Json json;

	private final RowMapper<Delivery> rowMapper = this::mapRow;

	public DeliveryRepository(JdbcClient jdbc, Json json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/**
	 * Adds a pending delivery that is due now. Firing and resolved deliveries exist at most
	 * once per notification, occurrence and output.
	 * @return whether the delivery was added
	 */
	public boolean insert(long notificationId, long occurrenceId, DeliveryKind kind, int outputIndex,
			NotificationOutput output, String groupKey, String detail, Instant now) {
		return this.jdbc.sql("""
				insert into notification_delivery (notification_id, occurrence_id, kind, output_index, output, group_key,
				                                   detail, next_attempt_at, created_at)
				values (:notificationId, :occurrenceId, :kind, :outputIndex, cast(:output as jsonb), :groupKey, :detail,
				        :now, :now)
				on conflict (notification_id, occurrence_id, kind, output_index) where kind in ('FIRING', 'RESOLVED')
				do nothing
				""")
			.param("notificationId", notificationId)
			.param("occurrenceId", occurrenceId)
			.param("kind", kind.name())
			.param("outputIndex", outputIndex)
			.param("output", this.json.write(output))
			.param("groupKey", groupKey, Types.VARCHAR)
			.param("detail", detail, Types.VARCHAR)
			.param("now", Sql.ts(now))
			.update() == 1;
	}

	/**
	 * Locks pending deliveries that are due, oldest first. Rows locked by another
	 * transaction (another instance sending them) are skipped. Must run in a transaction.
	 */
	public List<Delivery> lockDue(Instant now, int limit) {
		return this.jdbc.sql(SELECT_SQL + """
				 where d.status = 'PENDING' and d.next_attempt_at <= :now
				 order by d.id
				 limit :limit
				 for update of d skip locked
				""").param("now", Sql.ts(now)).param("limit", limit).query(this.rowMapper).list();
	}

	public void markDone(long id, DeliveryStatus status, Instant now) {
		this.jdbc.sql("""
				update notification_delivery
				   set status = :status, sent_at = case when :status = 'SENT' then :now end, error = null
				 where id = :id
				""").param("id", id).param("status", status.name()).param("now", Sql.ts(now)).update();
	}

	/** Records a failed attempt; the delivery is retried at {@code retryAt}, or fails for good when that is null. */
	public void markAttemptFailed(long id, String error, Instant retryAt) {
		this.jdbc.sql("""
				update notification_delivery
				   set attempts = attempts + 1, error = :error,
				       status = case when cast(:retryAt as timestamptz) is null then 'FAILED' else 'PENDING' end,
				       next_attempt_at = coalesce(cast(:retryAt as timestamptz), next_attempt_at)
				 where id = :id
				""").param("id", id).param("error", error, Types.VARCHAR).param("retryAt", Sql.ts(retryAt)).update();
	}

	/** Whether a firing message to the notification for this occurrence was or will be sent. */
	public boolean hasFiringSentOrPending(long notificationId, long occurrenceId) {
		return this.jdbc.sql("""
				select exists (select 1 from notification_delivery
				                where notification_id = :n and occurrence_id = :o and kind = 'FIRING'
				                  and status in ('PENDING', 'SENT'))
				""").param("n", notificationId).param("o", occurrenceId).query(Boolean.class).single();
	}

	/** Whether the group was already reported as flapping since the given instant. */
	public boolean flappingNotifiedSince(long notificationId, String groupKey, Instant since) {
		return this.jdbc.sql("""
				select exists (select 1 from notification_delivery
				                where notification_id = :n and kind = 'FLAPPING' and group_key = :g
				                  and created_at >= :since)
				""").param("n", notificationId).param("g", groupKey).param("since", Sql.ts(since)).query(Boolean.class).single();
	}

	/**
	 * Open occurrences of the notification whose last firing or repeat delivery was created
	 * before {@code dueBefore}.
	 */
	public List<Long> findDueForRepeat(long notificationId, Instant dueBefore) {
		return this.jdbc.sql("""
				select d.occurrence_id
				  from notification_delivery d
				  join alert_occurrence o on o.id = d.occurrence_id
				 where d.notification_id = :n and d.kind in ('FIRING', 'REPEAT')
				   and o.state in ('FIRING', 'AWAITING_MANUAL_RESOLVE')
				 group by d.occurrence_id
				having max(d.created_at) <= :dueBefore
				""").param("n", notificationId).param("dueBefore", Sql.ts(dueBefore)).query(Long.class).list();
	}

	/** The latest deliveries for alerts within the access scope, newest first. */
	public List<Delivery> findRecent(AccessScope scope, int limit) {
		Map<String, Object> params = new HashMap<>();
		params.put("limit", limit);
		return this.jdbc.sql(SELECT_SQL + " where true" + scope.sqlCondition(params) + " order by d.id desc limit :limit")
			.params(params)
			.query(this.rowMapper)
			.list();
	}

	public List<Delivery> findByOccurrence(long occurrenceId) {
		return this.jdbc.sql(SELECT_SQL + " where d.occurrence_id = :o order by d.id")
			.param("o", occurrenceId)
			.query(this.rowMapper)
			.list();
	}

	public int deleteCreatedBefore(Instant cutoff) {
		return this.jdbc.sql("delete from notification_delivery where created_at < :cutoff and status <> 'PENDING'")
			.param("cutoff", Sql.ts(cutoff))
			.update();
	}

	private Delivery mapRow(ResultSet rs, int rowNum) throws SQLException {
		return new Delivery(rs.getLong("id"), rs.getLong("notification_id"), rs.getString("notification_name"),
				rs.getLong("occurrence_id"), rs.getString("alertname"), this.json.readStringMap(rs.getString("labels")),
				DeliveryKind.valueOf(rs.getString("kind")), rs.getInt("output_index"),
				this.json.read(rs.getString("output"), NotificationOutput.class), rs.getString("group_key"),
				rs.getString("detail"), DeliveryStatus.valueOf(rs.getString("status")), rs.getInt("attempts"),
				Sql.instant(rs, "next_attempt_at"), Sql.instant(rs, "created_at"), Sql.instant(rs, "sent_at"),
				rs.getString("error"));
	}

}
