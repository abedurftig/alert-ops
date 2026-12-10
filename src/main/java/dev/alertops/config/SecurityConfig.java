package dev.alertops.config;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.RequestHeaderRequestMatcher;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Two filter chains:
 * <ul>
 * <li>{@code /api/**}: stateless JWT resource server for Alertmanager (client
 * credentials grant, realm role {@code alert-ingest}).</li>
 * <li>everything else: OIDC login against Keycloak for the UI with realm roles
 * {@code viewer < operator < admin}.</li>
 * </ul>
 * Roles are read from the flat {@code roles} claim (see the Keycloak realm export) with
 * a fallback to Keycloak's default {@code realm_access.roles}.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

	public static final String ROLE_VIEWER = "viewer";

	public static final String ROLE_OPERATOR = "operator";

	public static final String ROLE_ADMIN = "admin";

	public static final String ROLE_INGEST = "alert-ingest";

	@Bean
	@Order(1)
	SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {
		JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
		converter.setJwtGrantedAuthoritiesConverter(SecurityConfig::authorities);
		converter.setPrincipalClaimName("azp");
		http.securityMatcher("/api/**")
			.authorizeHttpRequests(auth -> auth.anyRequest().hasRole(ROLE_INGEST))
			.oauth2ResourceServer(rs -> rs.jwt(jwt -> jwt.decoder(jwtDecoder).jwtAuthenticationConverter(converter)))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.csrf(AbstractHttpConfigurer::disable);
		return http.build();
	}

	@Bean
	@Order(2)
	SecurityFilterChain uiSecurityFilterChain(HttpSecurity http, AlertOpsProperties properties) throws Exception {
		http.authorizeHttpRequests(auth -> auth
			.requestMatchers("/actuator/health/**", "/actuator/info", "/webjars/**", "/css/**", "/js/**",
					"/favicon.svg", "/error")
			.permitAll()
			.requestMatchers(HttpMethod.POST, "/alerts/**", "/aggregations/group/resolve", "/silences/**",
					"/notifications/**")
			.hasRole(ROLE_OPERATOR)
			.requestMatchers("/silences/new", "/silences/matcher-row", "/silences/*/edit", "/notifications/new",
					"/notifications/matcher-row", "/notifications/*/edit")
			.hasRole(ROLE_OPERATOR)
			.requestMatchers(HttpMethod.POST, "/rules/**")
			.hasRole(ROLE_ADMIN)
			.requestMatchers(HttpMethod.DELETE, "/rules/**")
			.hasRole(ROLE_ADMIN)
			.requestMatchers("/rules/new", "/rules/*/edit", "/rules/matcher-row")
			.hasRole(ROLE_ADMIN)
			.anyRequest()
			.hasRole(ROLE_VIEWER))
			.oauth2Login(Customizer.withDefaults())
			.logout(l -> l.logoutSuccessHandler(keycloakLogout(properties.oidc().endSessionUri())))
			// HTMX requests cannot follow a redirect to the Keycloak login page; answer
			// 401 and let the page show a "session expired" notice.
			.exceptionHandling(ex -> ex.defaultAuthenticationEntryPointFor(
					new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), new RequestHeaderRequestMatcher("HX-Request")))
			.requestCache(cache -> cache.requestCache(pageRequestCache()));
		return http.build();
	}

	/**
	 * Remembers only page loads for the redirect after login. A saved HTMX request would be
	 * replayed on {@code /?continue} including its {@code HX-Request} header, so the next page
	 * load got the empty 401 meant for HTMX (which Safari saves as an "Unknown" download) or,
	 * once logged in, only a page fragment.
	 */
	private static RequestCache pageRequestCache() {
		HttpSessionRequestCache cache = new HttpSessionRequestCache();
		cache.setRequestMatcher(new AndRequestMatcher(
				PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/**"),
				new NegatedRequestMatcher(new RequestHeaderRequestMatcher("HX-Request")),
				new NegatedRequestMatcher(PathPatternRequestMatcher.withDefaults().matcher("/favicon.*"))));
		return cache;
	}

	/**
	 * RP-initiated logout at Keycloak (the end-session endpoint is configured explicitly
	 * because provider discovery is not used).
	 */
	private static LogoutSuccessHandler keycloakLogout(String endSessionUri) {
		return (request, response, authentication) -> {
			String home = ServletUriComponentsBuilder.fromContextPath(request).path("/").toUriString();
			UriComponentsBuilder target = UriComponentsBuilder.fromUriString(endSessionUri)
				.queryParam("post_logout_redirect_uri", home);
			if (authentication != null && authentication.getPrincipal() instanceof OidcUser user) {
				target.queryParam("id_token_hint", user.getIdToken().getTokenValue());
			}
			response.sendRedirect(target.encode().build().toUriString());
		};
	}

	@Bean
	RoleHierarchy roleHierarchy() {
		return RoleHierarchyImpl.withDefaultRolePrefix()
			.role(ROLE_ADMIN)
			.implies(ROLE_OPERATOR)
			.role(ROLE_OPERATOR)
			.implies(ROLE_VIEWER)
			.build();
	}

	@Bean
	JwtDecoder jwtDecoder(AlertOpsProperties properties) {
		NimbusJwtDecoder decoder = NimbusJwtDecoder
			.withJwkSetUri(properties.oidc().backchannelRealmUrl() + "/protocol/openid-connect/certs")
			.build();
		decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(properties.oidc().realmUrl()));
		return decoder;
	}

	/**
	 * Maps Keycloak realm roles from the ID token / user info to granted authorities.
	 */
	@Bean
	OAuth2UserService<OidcUserRequest, OidcUser> oidcUserService() {
		OidcUserService delegate = new OidcUserService();
		return request -> {
			OidcUser user = delegate.loadUser(request);
			Set<GrantedAuthority> authorities = new HashSet<>(user.getAuthorities());
			authorities.addAll(rolesToAuthorities(user.getClaimAsStringList("roles"), realmAccessRoles(user.getClaims())));
			return new DefaultOidcUser(authorities, user.getIdToken(), user.getUserInfo(), "preferred_username");
		};
	}

	static Collection<GrantedAuthority> authorities(Jwt jwt) {
		return rolesToAuthorities(jwt.getClaimAsStringList("roles"), realmAccessRoles(jwt.getClaims()));
	}

	@SuppressWarnings("unchecked")
	private static List<String> realmAccessRoles(java.util.Map<String, Object> claims) {
		if (claims.get("realm_access") instanceof java.util.Map<?, ?> realmAccess
				&& realmAccess.get("roles") instanceof Collection<?> roles) {
			return ((Collection<Object>) roles).stream().map(String::valueOf).toList();
		}
		return List.of();
	}

	private static Set<GrantedAuthority> rolesToAuthorities(List<String> roles, List<String> realmAccessRoles) {
		Set<String> all = new HashSet<>(realmAccessRoles);
		if (roles != null) {
			all.addAll(roles);
		}
		return all.stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).collect(Collectors.toSet());
	}

}
