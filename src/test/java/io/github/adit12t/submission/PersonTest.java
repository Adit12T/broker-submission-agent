package io.github.adit12t.submission;

import io.github.adit12t.submission.security.Person;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class PersonTest {
    private final Person person = new Person(new Binder(new MapConfigurationPropertySource(Map.of())).bindOrCreate("app", AppProperties.class));

    private static JwtAuthenticationToken token(String client, String user, Duration loginAge) {
        var b = Jwt.withTokenValue("t").header("alg", "none").claim("azp", client).claim("preferred_username", user);
        if (loginAge != null) b.claim("auth_time", Instant.now().minus(loginAge));
        return new JwtAuthenticationToken(b.build(), List.of(), user);
    }

    @Test
    void onlyAPersonThroughTheDeskCanDecide() {
        assertThat(person.requirePerson(token("review-desk", "uma", null))).isEqualTo("uma");
        assertThatThrownBy(() -> person.requirePerson(token("triage-agent", "uma", null))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> person.requirePerson(token("review-desk", "service-account-review-desk", null))).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void releasingAFileNeedsAFreshLogin() {
        assertThatCode(() -> person.requireFreshLogin(token("review-desk", "uma", Duration.ofMinutes(5)))).doesNotThrowAnyException();
        assertThatThrownBy(() -> person.requireFreshLogin(token("review-desk", "uma", Duration.ofMinutes(16)))).isInstanceOf(Person.LoginTooOldException.class);
        assertThatThrownBy(() -> person.requireFreshLogin(token("review-desk", "uma", null))).as("no login time means not fresh").isInstanceOf(Person.LoginTooOldException.class);
    }
}
