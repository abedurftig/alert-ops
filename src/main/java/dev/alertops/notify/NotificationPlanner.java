package dev.alertops.notify;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.alertops.alert.AlertRepository.UpsertResult;
import dev.alertops.alert.AlertState;
import dev.alertops.alert.OccurrenceResolvedManually;
import dev.alertops.rule.RuleMatch;
import dev.alertops.support.Durations;
import dev.alertops.support.Sql;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Decides which notifications an alert change triggers and adds the deliveries (one per
 * output) in the caller's transaction. Sending happens later in the
 * {@link NotificationDispatcher}, which also checks silences and whether the notification
 * is still enabled.
 */
@Service
public class NotificationPlanner {

	private static final Logger log = LoggerFactory.getLogger(NotificationPlanner.class);

	private final NotificationMatcher matcher;

	private final DeliveryRepository deliveries;

	private final JdbcClient jdbc;

	private final ApplicationEventPublisher events;

	public NotificationPlanner(NotificationMatcher matcher, DeliveryRepository deliveries, JdbcClient jdbc,
			ApplicationEventPublisher events) {
		this.matcher = matcher;
		this.deliveries = deliveries;
		this.jdbc = jdbc;
		this.events = events;
	}

	/**
	 * Called for every alert of an Alertmanager webhook call after it was merged into its
	 * occurrence. A new occurrence that is open (firing, or a sticky alert first seen as
	 * resolved) is a firing; a firing occurrence that Alertmanager resolved without a sticky
	 * rule is a resolve. Repeated events change nothing and trigger nothing.
	 */
	public void occurrenceUpdated(UpsertResult result, Map<String, String> labels, RuleMatch rule, Instant now) {
		if (result.created() && result.state().isOpen()) {
			fired(result.id(), labels, rule, now);
		}
		else if (result.previous() == AlertState.FIRING && result.state() == AlertState.RESOLVED) {
			resolved(result.id(), labels, now);
		}
	}

	/**
	 * An operator resolved a (sticky) occurrence. Runs synchronously, so the deliveries
	 * are added in the resolving transaction.
	 */
	@EventListener
	void resolvedManually(OccurrenceResolvedManually event) {
		resolved(event.occurrenceId(), event.labels(), event.resolvedAt());
	}

	/** Adds a repeat of a still open occurrence (see {@link RepeatJob}). */
	public int repeat(Notification notification, long occurrenceId, Instant now) {
		int added = enqueue(notification, occurrenceId, DeliveryKind.REPEAT, null, null, now);
		published(added);
		return added;
	}

	private void fired(long occurrenceId, Map<String, String> labels, RuleMatch rule, Instant now) {
		int added = 0;
		for (Notification n : this.matcher.matching(labels)) {
			if (!n.isFlapMode()) {
				added += enqueue(n, occurrenceId, DeliveryKind.FIRING, null, null, now);
				continue;
			}
			String groupKey = groupKey(rule, labels);
			Instant since = now.minus(n.flapWindow());
			long fires = countFires(rule, labels, since);
			if (fires >= n.flapCount() && !this.deliveries.flappingNotifiedSince(n.id(), groupKey, since)) {
				String detail = "Fired " + fires + " times in the last " + human(n.flapWindow());
				added += enqueue(n, occurrenceId, DeliveryKind.FLAPPING, groupKey, detail, now);
			}
		}
		published(added);
	}

	private void resolved(long occurrenceId, Map<String, String> labels, Instant now) {
		int added = 0;
		for (Notification n : this.matcher.matching(labels)) {
			// Only tell those who were told about the firing (not silenced, not disabled).
			if (n.sendsResolved() && this.deliveries.hasFiringSentOrPending(n.id(), occurrenceId)) {
				added += enqueue(n, occurrenceId, DeliveryKind.RESOLVED, null, null, now);
			}
		}
		published(added);
	}

	private int enqueue(Notification n, long occurrenceId, DeliveryKind kind, String groupKey, String detail,
			Instant now) {
		int added = 0;
		for (int i = 0; i < n.outputs().size(); i++) {
			if (this.deliveries.insert(n.id(), occurrenceId, kind, i, n.outputs().get(i), groupKey, detail, now)) {
				added++;
			}
		}
		if (added > 0) {
			log.debug("Notification '{}': {} for occurrence {} queued ({} output(s))", n.name(), kind, occurrenceId,
					added);
		}
		return added;
	}

	private void published(int added) {
		if (added > 0) {
			this.events.publishEvent(new DeliveriesEnqueued(added));
		}
	}

	/**
	 * Occurrences of the same aggregation group (same rule, same values of its group-by
	 * labels) that started since the given instant, including the current one.
	 */
	private long countFires(RuleMatch rule, Map<String, String> labels, Instant since) {
		Map<String, Object> params = new HashMap<>();
		params.put("since", Sql.ts(since));
		StringBuilder sql = new StringBuilder("select count(*) from alert_occurrence o where o.starts_at >= :since");
		if (rule.isDefault()) {
			sql.append(" and o.rule_id is null");
		}
		else {
			sql.append(" and o.rule_id = :ruleId");
			params.put("ruleId", rule.ruleId());
		}
		List<String> groupBy = rule.groupBy();
		for (int i = 0; i < groupBy.size(); i++) {
			sql.append(" and coalesce(o.labels ->> :k").append(i).append(", '') = :v").append(i);
			params.put("k" + i, groupBy.get(i));
			params.put("v" + i, labels.getOrDefault(groupBy.get(i), ""));
		}
		return this.jdbc.sql(sql.toString()).params(params).query(Long.class).single();
	}

	/** {@code rule:7|alertname=X|namespace=y} (or {@code rule:default|…}). */
	static String groupKey(RuleMatch rule, Map<String, String> labels) {
		StringBuilder key = new StringBuilder("rule:").append(rule.isDefault() ? "default" : rule.ruleId());
		for (String label : rule.groupBy()) {
			key.append('|').append(label).append('=').append(labels.getOrDefault(label, ""));
		}
		return key.toString();
	}

	private static String human(java.time.Duration d) {
		return Durations.format(d);
	}

}
