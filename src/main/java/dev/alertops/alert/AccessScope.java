package dev.alertops.alert;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import dev.alertops.matcher.MatchOp;
import dev.alertops.matcher.Matcher;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/**
 * The clusters and namespaces a user may see, from the {@code clusters} and
 * {@code namespaces} claims of their ID token (Keycloak group or user attributes).
 * An empty set leaves that dimension unrestricted. When a dimension is restricted, alerts
 * without that label are not visible.
 */
public record AccessScope(Set<String> clusters, Set<String> namespaces) {

	public static final String CLUSTERS_CLAIM = "clusters";

	public static final String NAMESPACES_CLAIM = "namespaces";

	public static final AccessScope UNRESTRICTED = new AccessScope(Set.of(), Set.of());

	public AccessScope {
		clusters = normalize(clusters);
		namespaces = normalize(namespaces);
	}

	/** The scope of the logged-in user; users without the claims (or not logged in via OIDC) are unrestricted. */
	public static AccessScope from(Authentication authentication) {
		if (authentication != null && authentication.getPrincipal() instanceof OidcUser user) {
			return new AccessScope(normalize(claimValues(user, CLUSTERS_CLAIM)),
					normalize(claimValues(user, NAMESPACES_CLAIM)));
		}
		return UNRESTRICTED;
	}

	public boolean isRestricted() {
		return !this.clusters.isEmpty() || !this.namespaces.isEmpty();
	}

	public boolean allows(Map<String, String> labels) {
		return allows(this.clusters, labels.get(LabelFilter.CLUSTER))
				&& allows(this.namespaces, labels.get(LabelFilter.NAMESPACE));
	}

	/**
	 * SQL conditions on {@code alert_occurrence o}, each starting with {@code " and "}; empty
	 * when unrestricted. Values are bound as list parameters.
	 */
	public String sqlCondition(Map<String, Object> params) {
		return sqlCondition("o.labels", params);
	}

	/**
	 * SQL conditions on a JSON labels expression (e.g. {@code o.labels} or
	 * {@code a -> 'labels'}), each starting with {@code " and "}.
	 */
	public String sqlCondition(String labelsExpression, Map<String, Object> params) {
		StringBuilder sql = new StringBuilder();
		if (!this.clusters.isEmpty()) {
			sql.append(" and coalesce(").append(labelsExpression).append(" ->> 'cluster', '') in (:scopeClusters)");
			params.put("scopeClusters", List.copyOf(this.clusters));
		}
		if (!this.namespaces.isEmpty()) {
			sql.append(" and coalesce(").append(labelsExpression).append(" ->> 'namespace', '') in (:scopeNamespaces)");
			params.put("scopeNamespaces", List.copyOf(this.namespaces));
		}
		return sql.toString();
	}

	/**
	 * Whether matchers confine what they select to this scope: for each restricted
	 * dimension (cluster, namespace) there is an {@code =} matcher with an allowed value.
	 * Because all matchers must match, nothing outside the scope can be selected.
	 */
	public boolean confines(List<Matcher> matchers) {
		return pinned(this.clusters, LabelFilter.CLUSTER, matchers)
				&& pinned(this.namespaces, LabelFilter.NAMESPACE, matchers);
	}

	/** Explains to a restricted user which matchers {@link #confines} requires. */
	public String confinementHint() {
		StringBuilder message = new StringBuilder("Your access is restricted, so this needs ");
		if (!this.clusters.isEmpty()) {
			message.append("a cluster=\"…\" matcher with one of: ").append(String.join(", ", this.clusters));
		}
		if (!this.clusters.isEmpty() && !this.namespaces.isEmpty()) {
			message.append(" and ");
		}
		if (!this.namespaces.isEmpty()) {
			message.append("a namespace=\"…\" matcher with one of: ").append(String.join(", ", this.namespaces));
		}
		return message.toString();
	}

	private static boolean pinned(Set<String> allowed, String label, List<Matcher> matchers) {
		return allowed.isEmpty() || matchers.stream()
			.anyMatch(m -> m.op() == MatchOp.EQUAL && m.label().equals(label) && allowed.contains(m.value()));
	}

	/** Two-line description for a tooltip: {@code "Clusters: a, b\nNamespaces: c"}. */
	public String describe() {
		String c = this.clusters.isEmpty() ? "all" : String.join(", ", this.clusters);
		String n = this.namespaces.isEmpty() ? "all" : String.join(", ", this.namespaces);
		return "Clusters: " + c + "\nNamespaces: " + n;
	}

	private static boolean allows(Set<String> allowed, String value) {
		return allowed.isEmpty() || allowed.contains((value != null) ? value : "");
	}

	private static Collection<String> claimValues(OidcUser user, String claim) {
		Object value = user.getClaims().get(claim);
		if (value instanceof Collection<?> values) {
			return values.stream().filter(Objects::nonNull).map(String::valueOf).toList();
		}
		if (value instanceof String single) {
			return List.of(single);
		}
		return List.of();
	}

	private static Set<String> normalize(Collection<String> values) {
		Set<String> result = new TreeSet<>();
		if (values != null) {
			values.stream().filter(Objects::nonNull).map(String::strip).filter(v -> !v.isEmpty()).forEach(result::add);
		}
		return Collections.unmodifiableSet(result);
	}

}
