package dev.alertops.silence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import dev.alertops.matcher.Matcher;
import dev.alertops.support.Json;
import dev.alertops.support.Sql;
import tools.jackson.core.type.TypeReference;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SilenceRepository {

	private static final TypeReference<List<Matcher>> MATCHERS = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final Json json;

	private final RowMapper<Silence> rowMapper = this::mapRow;

	public SilenceRepository(JdbcClient jdbc, Json json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** Silences that are active at {@code now}. */
	public List<Silence> findActive(Instant now) {
		return this.jdbc.sql("select * from silence where starts_at <= :now and ends_at > :now order by ends_at, id")
			.param("now", Sql.ts(now))
			.query(this.rowMapper)
			.list();
	}

	/** Silences that are active or start in the future. */
	public List<Silence> findCurrent(Instant now) {
		return this.jdbc.sql("select * from silence where ends_at > :now order by starts_at, ends_at, id")
			.param("now", Sql.ts(now))
			.query(this.rowMapper)
			.list();
	}

	/** Silences that ended between {@code since} and {@code now}, most recent first. */
	public List<Silence> findEndedBetween(Instant since, Instant now) {
		return this.jdbc.sql("select * from silence where ends_at > :since and ends_at <= :now order by ends_at desc, id")
			.param("since", Sql.ts(since))
			.param("now", Sql.ts(now))
			.query(this.rowMapper)
			.list();
	}

	public Optional<Silence> findById(long id) {
		return this.jdbc.sql("select * from silence where id = :id").param("id", id).query(this.rowMapper).optional();
	}

	public long insert(Silence silence) {
		return this.jdbc.sql("""
				insert into silence (matchers, starts_at, ends_at, comment, created_by, created_at)
				values (cast(:matchers as jsonb), :startsAt, :endsAt, :comment, :createdBy, :createdAt)
				returning id
				""")
			.param("matchers", this.json.write(silence.matchers()))
			.param("startsAt", Sql.ts(silence.startsAt()))
			.param("endsAt", Sql.ts(silence.endsAt()))
			.param("comment", silence.comment())
			.param("createdBy", silence.createdBy())
			.param("createdAt", Sql.ts(silence.createdAt()))
			.query(Long.class)
			.single();
	}

	/**
	 * Changes the matchers, end and comment of a silence that has not ended yet.
	 * @return whether the silence was still running (or pending)
	 */
	public boolean update(long id, List<Matcher> matchers, Instant endsAt, String comment, String user, Instant now) {
		return this.jdbc.sql("""
				update silence
				   set matchers = cast(:matchers as jsonb), ends_at = :endsAt, comment = :comment,
				       updated_by = :user, updated_at = :now
				 where id = :id and ends_at > :now
				""")
			.param("id", id)
			.param("matchers", this.json.write(matchers))
			.param("endsAt", Sql.ts(endsAt))
			.param("comment", comment)
			.param("user", user)
			.param("now", Sql.ts(now))
			.update() == 1;
	}

	/**
	 * Ends a silence that has not ended yet. A silence that has not started is ended at its
	 * start, so it never becomes active.
	 * @return whether the silence was still running (or pending)
	 */
	public boolean expire(long id, String user, Instant now) {
		return this.jdbc.sql("""
				update silence
				   set ends_at = greatest(starts_at, :now), expired_by = :user, expired_at = :now
				 where id = :id and ends_at > :now
				""").param("id", id).param("user", user).param("now", Sql.ts(now)).update() == 1;
	}

	private Silence mapRow(ResultSet rs, int rowNum) throws SQLException {
		return new Silence(rs.getLong("id"), this.json.read(rs.getString("matchers"), MATCHERS),
				Sql.instant(rs, "starts_at"), Sql.instant(rs, "ends_at"), rs.getString("comment"),
				rs.getString("created_by"), Sql.instant(rs, "created_at"), rs.getString("expired_by"),
				Sql.instant(rs, "expired_at"), rs.getString("updated_by"), Sql.instant(rs, "updated_at"));
	}

}
