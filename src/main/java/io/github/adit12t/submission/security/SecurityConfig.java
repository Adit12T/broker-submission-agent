package io.github.adit12t.submission.security;

import io.github.adit12t.submission.AppProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.authority.mapping.GrantedAuthoritiesMapper;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.oidc.user.OidcUserAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Two doors with different keys. Agents use /mcp with a token for the MCP audience. People use the review desk with a
 * login session. A token for one door does not open the other one.
 */
@Configuration
public class SecurityConfig {
    public static final String MCP_AUDIENCE = "submission-mcp";
    public static final String API_AUDIENCE = "submission-api";
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; "
            + "form-action 'self'; base-uri 'none'; frame-ancestors 'none'";

    @Bean
    @Order(1)
    SecurityFilterChain mcp(HttpSecurity http, AppProperties props, @Value("${app.oidc.issuer}") String issuer, @Value("${app.oidc.jwks}") String jwks) throws Exception {
        return http.securityMatcher("/mcp", "/mcp/**", "/.well-known/oauth-protected-resource/**", "/.well-known/oauth-protected-resource")
                .authorizeHttpRequests(a -> a.requestMatchers("/.well-known/**").permitAll().anyRequest().authenticated())
                .csrf(c -> c.ignoringRequestMatchers(r -> r.getCookies() == null))   // only a browser sends cookies; agents use a bearer token
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(o -> o
                        .protectedResourceMetadata(m -> m.protectedResourceMetadataCustomizer(b -> b
                                .resource(props.baseUrl() + "/mcp").authorizationServer(issuer).scope("submissions:read").scope("drafts:write")))
                        .jwt(j -> j.decoder(decoder(issuer, jwks, MCP_AUDIENCE))))
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain desk(HttpSecurity http, AppProperties props, JsonMapper json, ClientRegistrationRepository clients, @Value("${app.oidc.issuer}") String issuer, @Value("${app.oidc.jwks}") String jwks) throws Exception {
        var pkce = new DefaultOAuth2AuthorizationRequestResolver(clients, "/oauth2/authorization");
        pkce.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce().andThen(r -> {
            // The desk sends the person here again when a login is too old for the action.
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a && a.getRequest().getParameter("again") != null) {
                r.additionalParameters(p -> p.put("prompt", "login"));
            }
        }));
        return http
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health/**", "/", "/index.html", "/desk.css", "/desk.js", "/favicon.svg", "/error").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/inbound").hasRole("INTAKE")
                        .requestMatchers("/api/me").authenticated()
                        .requestMatchers("/api/**").hasAnyRole("ASSISTANT", "UNDERWRITER")
                        .anyRequest().denyAll())
                .csrf(c -> c.spa())
                .headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives(CSP)).referrerPolicy(r -> r.policy(
                        org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
                .exceptionHandling(e -> e.defaultAuthenticationEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), PathPatternRequestMatcher.withDefaults().matcher("/api/**")))
                .oauth2Login(o -> o.authorizationEndpoint(e -> e.authorizationRequestResolver(pkce)).userInfoEndpoint(u -> u.userAuthoritiesMapper(idTokenRoles())).defaultSuccessUrl("/", true))
                .logout(l -> l.logoutUrl("/api/logout").logoutSuccessHandler((q, r, x) -> {
                    // Keycloak has its own session. If it stays open, the next person on this computer gets in without a password.
                    String page = UriComponentsBuilder.fromUriString(issuer + "/protocol/openid-connect/logout").queryParam("client_id", "review-desk")
                            .queryParam("post_logout_redirect_uri", "{back}").encode().buildAndExpand(props.baseUrl() + "/").toUriString();
                    r.setContentType("application/json");
                    json.writeValue(r.getOutputStream(), Map.of("location", page));
                }))
                .oauth2ResourceServer(o -> o.jwt(j -> j.decoder(decoder(issuer, jwks, API_AUDIENCE)).jwtAuthenticationConverter(SecurityConfig::convert)))
                .build();
    }

    static JwtDecoder decoder(String issuer, String jwks, String audience) {
        NimbusJwtDecoder d = NimbusJwtDecoder.withJwkSetUri(jwks).build();
        d.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<Object>("aud", aud -> aud instanceof Collection<?> c ? c.contains(audience) : audience.equals(aud))));
        return d;
    }

    private static AbstractAuthenticationToken convert(Jwt jwt) {
        return new JwtAuthenticationToken(jwt, roles(jwt.getClaims()), jwt.getClaimAsString("preferred_username"));
    }

    private static GrantedAuthoritiesMapper idTokenRoles() {
        return authorities -> {
            Set<GrantedAuthority> out = new HashSet<>();
            authorities.forEach(a -> { if (a instanceof OidcUserAuthority o) out.addAll(roles(o.getIdToken().getClaims())); });
            return out;
        };
    }

    /** Only the three known roles count. */
    static List<GrantedAuthority> roles(Map<String, Object> claims) {
        if (!(claims.get("realm_access") instanceof Map<?, ?> m) || !(m.get("roles") instanceof Collection<?> roles)) return List.of();
        return Set.of("intake", "assistant", "underwriter").stream().filter(roles::contains)
                .<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r.toUpperCase())).toList();
    }
}
