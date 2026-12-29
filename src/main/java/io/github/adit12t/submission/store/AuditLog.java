package io.github.adit12t.submission.store;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/** An append-only log. Each row holds the hash of the row before it, so a changed or removed row shows. */
@Component
public class AuditLog {
    private static final long LOCK = 4_071_992L;
    private final JdbcClient db;

    public AuditLog(JdbcClient db) { this.db = db; }

    public record Event(long seq, UUID submissionId, Instant at, String actor, String action, String detail, String prevHash, String hash) {}
    public record Verification(boolean intact, long events, Long firstBadSeq) {}

    @Transactional
    public void append(UUID submission, String actor, String action, String detail) {
        db.sql("select pg_advisory_xact_lock(:k)").param("k", LOCK).query((rs, i) -> 1).single();
        String prev = db.sql("select hash from audit_event order by seq desc limit 1").query(String.class).optional().orElse("");
        Instant at = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        db.sql("insert into audit_event(submission_id, at, actor, action, detail, prev_hash, hash) values (:s, :at, :a, :x, :d, :p, :h)")
                .param("s", submission).param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC)).param("a", actor).param("x", action)
                .param("d", detail).param("p", prev).param("h", hash(prev, submission, at, actor, action, detail)).update();
    }

    public List<Event> of(UUID submission) {
        return db.sql("select * from audit_event where submission_id = :s order by seq").param("s", submission).query((rs, i) -> map(rs)).list();
    }

    @Transactional(readOnly = true)
    public Verification verify() {
        String prev = "";
        long n = 0;
        for (Event e : db.sql("select * from audit_event order by seq").query((rs, i) -> map(rs)).list()) {
            n++;
            if (!e.prevHash().equals(prev) || !e.hash().equals(hash(prev, e.submissionId(), e.at(), e.actor(), e.action(), e.detail()))) {
                return new Verification(false, n, e.seq());
            }
            prev = e.hash();
        }
        return new Verification(true, n, null);
    }

    private static String hash(String prev, UUID s, Instant at, String actor, String action, String detail) {
        return Hashes.sha256(prev, String.valueOf(s), at.toString(), actor, action, detail);
    }

    private static Event map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Event(rs.getLong("seq"), rs.getObject("submission_id", UUID.class), rs.getObject("at", OffsetDateTime.class).toInstant(),
                rs.getString("actor"), rs.getString("action"), rs.getString("detail"), rs.getString("prev_hash"), rs.getString("hash"));
    }
}
