package dev.alertops.alert;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

import static org.assertj.core.api.Assertions.assertThat;

class AccessScopeTest {

	private static final AccessScope SCOPE = new AccessScope(Set.of("k8s_test", "k8s_prod"), Set.of("ccg-eai"));

	@Test
	void allowsOnlyAlertsInBothLists() {
		assertThat(SCOPE.allows(Map.of("cluster", "k8s_test", "namespace", "ccg-eai"))).isTrue();
		assertThat(SCOPE.allows(Map.of("cluster", "k8s_prod", "namespace", "ccg-eai"))).isTrue();
		assertThat(SCOPE.allows(Map.of("cluster", "k8s_dev", "namespace", "ccg-eai"))).isFalse();
		assertThat(SCOPE.allows(Map.of("cluster", "k8s_test", "namespace", "other"))).isFalse();
	}

	@Test
	void missingLabelIsNotAllowedWhenThatDimensionIsRestricted() {
		assertThat(SCOPE.allows(Map.of("cluster", "k8s_test"))).isFalse();
		assertThat(SCOPE.allows(Map.of())).isFalse();
	}

	@Test
	void emptyListLeavesThatDimensionUnrestricted() {
		AccessScope clustersOnly = new AccessScope(Set.of("k8s_test"), Set.of());
		assertThat(clustersOnly.isRestricted()).isTrue();
		assertThat(clustersOnly.allows(Map.of("cluster", "k8s_test"))).isTrue();
		assertThat(clustersOnly.allows(Map.of("cluster", "k8s_test", "namespace", "anything"))).isTrue();
		assertThat(AccessScope.UNRESTRICTED.isRestricted()).isFalse();
		assertThat(AccessScope.UNRESTRICTED.allows(Map.of())).isTrue();
	}

	@Test
	void sqlConditionBindsListParameters() {
		Map<String, Object> params = new HashMap<>();
		String sql = SCOPE.sqlCondition(params);
		assertThat(sql).isEqualTo(" and coalesce(o.labels ->> 'cluster', '') in (:scopeClusters)"
				+ " and coalesce(o.labels ->> 'namespace', '') in (:scopeNamespaces)");
		assertThat(params).containsEntry("scopeClusters", List.of("k8s_prod", "k8s_test"))
			.containsEntry("scopeNamespaces", List.of("ccg-eai"));
		assertThat(AccessScope.UNRESTRICTED.sqlCondition(new HashMap<>())).isEmpty();
	}

	@Test
	void readsClaimsOfOidcUser() {
		OidcIdToken token = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(60),
				Map.of("sub", "u1", "clusters", List.of("k8s_test", " k8s_prod "), "namespaces", "ccg-eai"));
		DefaultOidcUser user = new DefaultOidcUser(List.of(), token);
		AccessScope scope = AccessScope.from(new OAuth2AuthenticationToken(user, List.of(), "keycloak"));
		assertThat(scope).isEqualTo(SCOPE);
		assertThat(scope.describe()).isEqualTo("Clusters: k8s_prod, k8s_test\nNamespaces: ccg-eai");
		assertThat(new AccessScope(Set.of("k8s_test"), Set.of()).describe())
			.isEqualTo("Clusters: k8s_test\nNamespaces: all");
	}

	@Test
	void usersWithoutClaimsOrOidcAreUnrestricted() {
		OidcIdToken token = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(60), Map.of("sub", "u1"));
		assertThat(AccessScope.from(new OAuth2AuthenticationToken(new DefaultOidcUser(List.of(), token), List.of(),
				"keycloak")))
			.isEqualTo(AccessScope.UNRESTRICTED);
		assertThat(AccessScope.from(new UsernamePasswordAuthenticationToken("x", "y"))).isEqualTo(AccessScope.UNRESTRICTED);
		assertThat(AccessScope.from(null)).isEqualTo(AccessScope.UNRESTRICTED);
	}

}
