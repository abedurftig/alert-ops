package dev.alertops.notify;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.alertops.matcher.Matcher;
import dev.alertops.support.Json;
import dev.alertops.support.Sql;
import tools.jackson.core.type.TypeReference;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationRepository {

	private static final TypeReference<List<Matcher>> MATCHERS = new TypeReference<>() {
	};

	private static final TypeReference<List<NotificationOutput>> OUTPUTS = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final Json json;

	private final RowMapper<Notification> rowMapper = this::mapRow;

	public NotificationRepository(JdbcClient jdbc, Json json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	public List<Notification> findAll() {
		return this.jdbc.sql("select * from notification order by lower(name), id").query(this.rowMapper).list();
	}

	public List<Notification> findEnabled() {
		return this.jdbc.sql("select * from notification where enabled order by id").query(this.rowMapper).list();
	}

	public Optional<Notification> findById(long id) {
		return this.jdbc.sql("select * from notification where id = :id")
			.param("id", id)
			.query(this.rowMapper)
			.optional();
	}

	public long insert(Notification n, Instant now) {
		return this.jdbc.sql("""
				insert into notification (name, enabled, matchers, outputs, repeat_interval_seconds, notify_resolved,
				                          flap_count, flap_window_seconds, created_by, created_at)
				values (:name, :enabled, cast(:matchers as jsonb), cast(:outputs as jsonb), :repeat, :notifyResolved,
				        :flapCount, :flapWindow, :user, :now)
				returning id
				""").params(params(n, n.createdBy(), now)).query(Long.class).single();
	}

	public boolean update(Notification n, String user, Instant now) {
		return this.jdbc.sql("""
				update notification
				   set name = :name, enabled = :enabled, matchers = cast(:matchers as jsonb),
				       outputs = cast(:outputs as jsonb), repeat_interval_seconds = :repeat,
				       notify_resolved = :notifyResolved, flap_count = :flapCount,
				       flap_window_seconds = :flapWindow, updated_by = :user, updated_at = :now
				 where id = :id
				""").params(params(n, user, now)).param("id", n.id()).update() == 1;
	}

	public boolean setEnabled(long id, boolean enabled, String user, Instant now) {
		return this.jdbc.sql("""
				update notification set enabled = :enabled, updated_by = :user, updated_at = :now where id = :id
				""").param("id", id).param("enabled", enabled).param("user", user).param("now", Sql.ts(now)).update() == 1;
	}

	public boolean delete(long id) {
		return this.jdbc.sql("delete from notification where id = :id").param("id", id).update() == 1;
	}

	private Map<String, Object> params(Notification n, String user, Instant now) {
		Map<String, Object> params = new HashMap<>();
		params.put("name", n.name());
		params.put("enabled", n.enabled());
		params.put("matchers", this.json.write(n.matchers()));
		params.put("outputs", this.json.write(n.outputs()));
		params.put("repeat", seconds(n.repeatInterval()));
		params.put("notifyResolved", n.notifyResolved());
		params.put("flapCount", new SqlParameterValue(Types.INTEGER, n.flapCount()));
		params.put("flapWindow", seconds(n.flapWindow()));
		params.put("user", user);
		params.put("now", Sql.ts(now));
		return params;
	}

	private static SqlParameterValue seconds(Duration duration) {
		return new SqlParameterValue(Types.BIGINT, (duration != null) ? duration.toSeconds() : null);
	}

	private Notification mapRow(ResultSet rs, int rowNum) throws SQLException {
		Long repeat = Sql.nullableLong(rs, "repeat_interval_seconds");
		Long flapWindow = Sql.nullableLong(rs, "flap_window_seconds");
		int flapCount = rs.getInt("flap_count");
		Integer flap = rs.wasNull() ? null : flapCount;
		return new Notification(rs.getLong("id"), rs.getString("name"), rs.getBoolean("enabled"),
				this.json.read(rs.getString("matchers"), MATCHERS), this.json.read(rs.getString("outputs"), OUTPUTS),
				(repeat != null) ? Duration.ofSeconds(repeat) : null, rs.getBoolean("notify_resolved"), flap,
				(flapWindow != null) ? Duration.ofSeconds(flapWindow) : null, rs.getString("created_by"),
				Sql.instant(rs, "created_at"), rs.getString("updated_by"), Sql.instant(rs, "updated_at"));
	}

}
