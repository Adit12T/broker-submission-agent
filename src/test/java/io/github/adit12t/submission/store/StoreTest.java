package io.github.adit12t.submission.store;

import io.github.adit12t.submission.domain.Model.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Checks the rules that PostgreSQL itself keeps. Needs an empty test database: TEST_DB_URL, TEST_DB_USER, TEST_DB_PASSWORD. */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
class StoreTest {
    private JdbcClient db;
    private SubmissionStore store;
    private AuditLog audit;
    private UUID id;

    @BeforeEach
    void setUp() {
        var ds = new DriverManagerDataSource(System.getenv("TEST_DB_URL"), System.getenv("TEST_DB_USER"), System.getenv("TEST_DB_PASSWORD"));
        var flyway = Flyway.configure().dataSource(ds).cleanDisabled(false).load();
        flyway.clean();
        flyway.migrate();
        db = JdbcClient.create(ds);
        audit = new AuditLog(db);
        store = new SubmissionStore(db, JsonMapper.builder().build(), audit);
        id = store.open("<1@b>", "a@b.example", "A", "New", new byte[]{1}).submissionId();
    }

    private Draft draft(DraftKind k) { return store.saveDraft(id, k, "a@b.example", "s", "b", "agent"); }

    @Test
    void theDatabaseRefusesAnUnapprovedEmailOrFile() {
        assertThatThrownBy(() -> store.send(draft(DraftKind.BROKER_EMAIL).id())).hasMessageContaining("is not approved");
        assertThatThrownBy(() -> store.refer(draft(DraftKind.UNDERWRITER_FILE).id())).hasMessageContaining("is not approved");
    }

    @Test
    void anApprovedEmailIsSentOnceEvenWhenTheStepRunsAgain() {
        Draft d = draft(DraftKind.BROKER_EMAIL);
        store.decide(d.id(), d.sha256(), true, "asha", null);
        store.decide(d.id(), d.sha256(), true, "asha", null);
        store.send(d.id());
        store.send(d.id());
        assertThat(store.sent(id)).hasSize(1);
        assertThatThrownBy(() -> store.refer(d.id())).as("an approved email is not an approved file").hasMessageContaining("is not approved");
    }

    @Test
    void theTextOfADraftIsFixed() {
        Draft d = draft(DraftKind.BROKER_EMAIL);
        assertThatThrownBy(() -> db.sql("update draft set body = 'other' where id = :i").param("i", d.id()).update()).hasMessageContaining("is fixed");
        assertThatThrownBy(() -> store.decide(d.id(), "0", true, "asha", null)).isInstanceOf(IllegalStateException.class);
        Draft next = draft(DraftKind.BROKER_EMAIL);
        assertThat(store.draft(d.id()).status()).isEqualTo("SUPERSEDED");
        assertThat(next.version()).isEqualTo(2);
    }

    @Test
    void theAuditLogShowsAChange() {
        draft(DraftKind.BROKER_EMAIL);
        assertThat(audit.verify().intact()).isTrue();
        assertThatThrownBy(() -> db.sql("update audit_event set actor = 'x'").update()).hasMessageContaining("append-only");
        db.sql("alter table audit_event disable trigger audit_append_only").update();
        db.sql("update audit_event set actor = 'x' where seq = 1").update();
        assertThat(audit.verify().firstBadSeq()).isEqualTo(1);
    }
}
