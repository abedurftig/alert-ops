package dev.alertops.rule;

import java.sql.ResultSet;
import java.sql.SQLException;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class RuleRepository {

	private static final TypeReference<List<Matcher>> MATCHERS = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final Json json;

	private final RowMapper<HandlingRule> rowMapper = this::mapRow;

	public RuleRepository(JdbcClient jdbc, Json json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	public List<HandlingRule> findAll() {
		return this.jdbc.sql("select * from handling_rule order by priority, id").query(this.rowMapper).list();
	}

	public List<HandlingRule> findEnabled() {
		return this.jdbc.sql("select * from handling_rule where enabled order by priority, id")
			.query(this.rowMapper)
			.list();
	}

	public Optional<HandlingRule> findById(long id) {
		return this.jdbc.sql("select * from handling_rule where id = :id")
			.param("id", id)
			.query(this.rowMapper)
			.optional();
	}

	public long insert(HandlingRule rule, Instant now) {
		return this.jdbc.sql("""
				insert into handling_rule (name, description, priority, enabled, matchers, group_by, sticky,
				                           created_at, updated_at, updated_by)
				values (:name, :description, :priority, :enabled, cast(:matchers as jsonb), cast(:groupBy as jsonb),
				        :sticky, :now, :now, :updatedBy)
				returning id
				""")
			.params(params(rule, now))
			.query(Long.class)
			.single();
	}

	public boolean update(HandlingRule rule, Instant now) {
		return this.jdbc.sql("""
				update handling_rule
				   set name = :name, description = :description, priority = :priority, enabled = :enabled,
				       matchers = cast(:matchers as jsonb), group_by = cast(:groupBy as jsonb), sticky = :sticky,
				       updated_at = :now, updated_by = :updatedBy
				 where id = :id
				""").params(params(rule, now)).param("id", rule.id()).update() == 1;
	}

	public boolean delete(long id) {
		return this.jdbc.sql("delete from handling_rule where id = :id").param("id", id).update() == 1;
	}

	private Map<String, Object> params(HandlingRule rule, Instant now) {
		Map<String, Object> params = new HashMap<>();
		params.put("name", rule.name());
		params.put("description", rule.description());
		params.put("priority", rule.priority());
		params.put("enabled", rule.enabled());
		params.put("matchers", this.json.write(rule.matchers()));
		params.put("groupBy", this.json.write(rule.groupBy()));
		params.put("sticky", rule.sticky());
		params.put("now", Sql.ts(now));
		params.put("updatedBy", rule.updatedBy());
		return params;
	}

	private HandlingRule mapRow(ResultSet rs, int rowNum) throws SQLException {
		return new HandlingRule(rs.getLong("id"), rs.getString("name"), rs.getString("description"),
				rs.getInt("priority"), rs.getBoolean("enabled"), this.json.read(rs.getString("matchers"), MATCHERS),
				this.json.readStringList(rs.getString("group_by")), rs.getBoolean("sticky"),
				Sql.instant(rs, "created_at"), Sql.instant(rs, "updated_at"), rs.getString("updated_by"));
	}

}
