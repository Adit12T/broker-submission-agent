package io.github.adit12t.submission.security;

import io.github.adit12t.submission.AppProperties;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

/** Answers one question: is there a real person behind this request, and how fresh is the login? */
@Component
public class Person {
    private final AppProperties props;

    public Person(AppProperties props) { this.props = props; }

    /** The login is too old for this action (RFC 9470, OAuth 2.0 Step Up Authentication Challenge). */
    public static class LoginTooOldException extends RuntimeException {
        final long maxAgeSeconds;

        LoginTooOldException(long s) {
            super("Log in again to do this.");
            this.maxAgeSeconds = s;
        }
        public long maxAgeSeconds() { return maxAgeSeconds; }
    }

    public String name(Authentication a) {
        return a instanceof OAuth2AuthenticationToken t && t.getPrincipal() instanceof OidcUser u ? u.getPreferredUsername() : a.getName();
    }

    /** An agent or a service account can never pass this check, whatever roles it has. */
    public String requirePerson(Authentication a) {
        if (a instanceof JwtAuthenticationToken t) {
            String client = t.getToken().getClaimAsString("azp");
            String user = t.getToken().getClaimAsString("preferred_username");
            if (client == null || !props.trustedClients().contains(client) || user == null || user.startsWith("service-account-")) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only a person can do this, in the review desk.");
            }
        }
        return name(a);
    }

    public void requireFreshLogin(Authentication a) {
        Instant login = a instanceof OAuth2AuthenticationToken t && t.getPrincipal() instanceof OidcUser u ? u.getAuthenticatedAt()
                : a instanceof JwtAuthenticationToken j ? j.getToken().getClaimAsInstant("auth_time") : null;
        if (login == null || login.isBefore(Instant.now().minus(props.stepUp().maxAge()))) throw new LoginTooOldException(props.stepUp().maxAge().toSeconds());
    }

    public static boolean has(Authentication a, String role) {
        return a.getAuthorities().stream().anyMatch(g -> ("ROLE_" + role).equals(g.getAuthority()));
    }
}
