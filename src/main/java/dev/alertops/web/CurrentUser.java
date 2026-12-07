package dev.alertops.web;

import java.util.Collection;

import dev.alertops.alert.AccessScope;
import dev.alertops.config.SecurityConfig;

import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/**
 * The logged-in user as seen by templates.
 */
public record CurrentUser(String username, String displayName, boolean operator, boolean admin, AccessScope scope) {

	public static final CurrentUser ANONYMOUS = new CurrentUser("anonymous", "anonymous", false, false,
			AccessScope.UNRESTRICTED);

	public static CurrentUser from(Authentication authentication, RoleHierarchy roleHierarchy) {
		if (authentication == null || !authentication.isAuthenticated()) {
			return ANONYMOUS;
		}
		Collection<? extends GrantedAuthority> reachable = roleHierarchy
			.getReachableGrantedAuthorities(authentication.getAuthorities());
		String displayName = authentication.getName();
		if (authentication.getPrincipal() instanceof OidcUser oidc && oidc.getFullName() != null) {
			displayName = oidc.getFullName();
		}
		return new CurrentUser(authentication.getName(), displayName,
				has(reachable, SecurityConfig.ROLE_OPERATOR), has(reachable, SecurityConfig.ROLE_ADMIN),
				AccessScope.from(authentication));
	}

	private static boolean has(Collection<? extends GrantedAuthority> authorities, String role) {
		return authorities.stream().anyMatch(a -> ("ROLE_" + role).equals(a.getAuthority()));
	}

}
