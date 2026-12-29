package io.github.adit12t.submission.store;

import io.github.adit12t.submission.domain.Model.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class SubmissionStore {
    private final JdbcClient db;
    private final JsonMapper json;
    private final AuditLog audit;

    public SubmissionStore(JdbcClient db, JsonMapper json, AuditLog audit) {
        this.db = db;
        this.json = json;
        this.audit = audit;
    }

    public record Row(UUID id, String reference, String brokerEmail, String brokerName, String subject, Status status, String insuredName,
                      LocalDate effectiveDate, String possibleDuplicateOf, Instant createdAt, Instant updatedAt) {}
    public record Inbound(String messageId, UUID submissionId, String reference, int round, boolean created) {}
    public record Step(String agent, String model, int inputTokens, int outputTokens, long durationMs, String outcome, Instant at) {}
    public record Sent(String recipient, String subject, String body, Instant at, Instant deliveredAt, String problem) {}
    public record Referral(String releasedBy, Instant at) {}

    // ---- inbound email ----------------------------------------------------------------------------

    public Optional<Inbound> findInbound(String messageId) {
        return db.sql("select e.message_id, e.submission_id, s.reference, e.round from inbound_email e join submission s on s.id = e.submission_id where e.message_id = :m")
                .param("m", messageId).query((rs, i) -> new Inbound(rs.getString(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4), false)).optional();
    }

    @Transactional
    public Inbound open(String messageId, String from, String fromName, String subject, byte[] raw) {
        UUID id = UUID.randomUUID();
        String ref = "SUB-" + db.sql("select nextval('submission_ref')").query(Long.class).single();
        db.sql("insert into submission(id, reference, message_id, broker_email, broker_name, subject, status) values (:i, :r, :m, :f, :n, :s, 'READING')")
                .param("i", id).param("r", ref).param("m", messageId).param("f", from).param("n", fromName).param("s", subject).update();
        db.sql("insert into inbound_email(message_id, submission_id, round, raw) values (:m, :i, 1, :raw)").param("m", messageId).param("i", id).param("raw", raw).update();
        audit.append(id, from, "SUBMISSION_RECEIVED", ref);
        return new Inbound(messageId, id, ref, 1, true);
    }

    @Transactional
    public Inbound reply(Row s, String messageId, byte[] raw) {
        db.sql("select id from submission where id = :i for update").param("i", s.id()).query((rs, i) -> 1).single();
        int round = 1 + db.sql("select max(round) from inbound_email where submission_id = :i").param("i", s.id()).query(Integer.class).single();
        db.sql("insert into inbound_email(message_id, submission_id, round, raw) values (:m, :i, :r, :raw)")
                .param("m", messageId).param("i", s.id()).param("r", round).param("raw", raw).update();
        audit.append(s.id(), s.brokerEmail(), "BROKER_REPLIED", "round " + round);
        return new Inbound(messageId, s.id(), s.reference(), round, true);
    }

    public byte[] raw(UUID submission, int round) {
        return db.sql("select raw from inbound_email where submission_id = :s and round = :r").param("s", submission).param("r", round)
                .query((rs, i) -> rs.getBytes(1)).single();
    }

    // ---- submission -------------------------------------------------------------------------------

    public Optional<Row> find(String reference) {
        return db.sql("select * from submission where reference = :r").param("r", reference).query((rs, i) -> row(rs)).optional();
    }

    public Row get(UUID id) {
        return db.sql("select * from submission where id = :i").param("i", id).query((rs, i) -> row(rs)).single();
    }

    public List<Row> list(String status, int limit) {
        return db.sql("select * from submission where (cast(:s as text) is null or status = :s) order by created_at desc limit :n")
                .param("s", status).param("n", limit).query((rs, i) -> row(rs)).list();
    }

    public void status(UUID id, Status status) {
        int changed = db.sql("update submission set status = :s, updated_at = now() where id = :i and status <> :s").param("s", status.name()).param("i", id).update();
        if (changed == 1) audit.append(id, "workflow", "STATUS", status.name());
    }

    // ---- documents --------------------------------------------------------------------------------

    /** Replaces the documents of one round, so that a retry of the reading step leaves no copies. */
    @Transactional
    public void saveDocuments(UUID submission, int round, List<Doc> docs) {
        db.sql("delete from document where submission_id = :s and round = :r").param("s", submission).param("r", round).update();
        for (Doc d : docs) {
            db.sql("insert into document(id, submission_id, round, name, kind, pages, flags) values (:i, :s, :r, :n, :k, cast(:p as jsonb), cast(:f as jsonb))")
                    .param("i", d.id()).param("s", submission).param("r", round).param("n", d.name()).param("k", d.kind().name())
                    .param("p", json.writeValueAsString(d.pages())).param("f", json.writeValueAsString(d.flags())).update();
        }
    }

    public List<Doc> documents(UUID submission) {
        return db.sql("select * from document where submission_id = :s order by round, (kind = 'EMAIL') desc, name, id").param("s", submission).query((rs, i) -> doc(rs)).list();
    }

    public Doc document(UUID id) {
        return db.sql("select * from document where id = :i").param("i", id).query((rs, i) -> doc(rs)).single();
    }

    public void saveExtraction(UUID doc, List<Candidate> candidates, LossRun lossRun) {
        db.sql("update document set extraction = cast(:e as jsonb), loss_run = cast(:l as jsonb) where id = :i")
                .param("e", json.writeValueAsString(candidates)).param("l", lossRun == null ? null : json.writeValueAsString(lossRun)).param("i", doc).update();
    }

    public List<Candidate> extraction(UUID doc) {
        return db.sql("select extraction from document where id = :i").param("i", doc)
                .query((rs, i) -> rs.getString(1) == null ? List.<Candidate>of() : json.readValue(rs.getString(1), new TypeReference<List<Candidate>>() {})).single();
    }

    public List<LossRun> lossRuns(UUID submission) {
        return db.sql("select loss_run from document where submission_id = :s and loss_run is not null order by round, name").param("s", submission)
                .query((rs, i) -> json.readValue(rs.getString(1), LossRun.class)).list();
    }

    // ---- analysis ---------------------------------------------------------------------------------

    @Transactional
    public void saveAnalysis(UUID submission, Analysis a) {
        db.sql("insert into analysis(submission_id, version, body) values (:s, :v, cast(:b as jsonb)) on conflict (submission_id, version) do update set body = excluded.body")
                .param("s", submission).param("v", a.version()).param("b", json.writeValueAsString(a)).update();
        String name = a.value("insured_name");
        String date = a.value("effective_date");
        // Two brokers can send the same risk. The person must see this before anyone answers.
        String duplicate = name == null ? null : db.sql("""
                        select reference from submission where id <> :s and created_at < (select created_at from submission where id = :s)
                        and lower(insured_name) = lower(:n) and effective_date is not distinct from cast(:d as date) order by created_at limit 1""")
                .param("s", submission).param("n", name).param("d", date).query(String.class).optional().orElse(null);
        db.sql("update submission set insured_name = :n, effective_date = cast(:d as date), possible_duplicate_of = :x, updated_at = now() where id = :s")
                .param("n", name).param("d", date).param("x", duplicate).param("s", submission).update();
    }

    public Optional<Analysis> analysis(UUID submission) {
        return db.sql("select body from analysis where submission_id = :s order by version desc limit 1").param("s", submission)
                .query((rs, i) -> json.readValue(rs.getString(1), Analysis.class)).optional();
    }

    // ---- drafts and decisions ---------------------------------------------------------------------

    @Transactional
    public Draft saveDraft(UUID submission, DraftKind kind, String recipient, String subject, String body, String author) {
        db.sql("select id from submission where id = :i for update").param("i", submission).query((rs, i) -> 1).single();
        supersede(submission);
        int version = 1 + db.sql("select coalesce(max(version), 0) from draft where submission_id = :s").param("s", submission).query(Integer.class).single();
        UUID id = UUID.randomUUID();
        String hash = Hashes.sha256(kind.name(), recipient, subject, body);
        db.sql("insert into draft(id, submission_id, kind, version, recipient, subject, body, sha256, author) values (:i, :s, :k, :v, :r, :u, :b, :h, :a)")
                .param("i", id).param("s", submission).param("k", kind.name()).param("v", version).param("r", recipient).param("u", subject)
                .param("b", body).param("h", hash).param("a", author).update();
        audit.append(submission, author, "DRAFT_CREATED", kind + " v" + version + " sha256 " + hash);
        return draft(id);
    }

    public void supersede(UUID submission) {
        db.sql("update draft set status = 'SUPERSEDED' where submission_id = :s and status = 'PENDING'").param("s", submission).update();
    }

    public Draft draft(UUID id) {
        return db.sql("select * from draft where id = :i").param("i", id).query((rs, i) -> draft(rs)).single();
    }

    public Optional<Draft> pendingDraft(UUID submission) {
        return db.sql("select * from draft where submission_id = :s and status = 'PENDING'").param("s", submission).query((rs, i) -> draft(rs)).optional();
    }

    public List<Draft> drafts(UUID submission) {
        return db.sql("select * from draft where submission_id = :s order by version desc").param("s", submission).query((rs, i) -> draft(rs)).list();
    }

    /** Safe to repeat: the same decision twice changes nothing. */
    @Transactional
    public void decide(UUID draftId, String sha256, boolean approve, String actor, String reason) {
        Draft d = draft(draftId);
        String wanted = approve ? "APPROVED" : "REJECTED";
        if (d.status().equals(wanted) && actor.equals(d.decidedBy())) return;
        int n = db.sql("update draft set status = :w, decided_by = :a, reason = :r, decided_at = now() where id = :i and status = 'PENDING' and sha256 = :h")
                .param("w", wanted).param("a", actor).param("r", reason).param("i", draftId).param("h", sha256).update();
        if (n != 1) throw new IllegalStateException("the draft is not pending or its text is different");
        audit.append(d.submissionId(), actor, "DRAFT_" + wanted, d.kind() + " v" + d.version() + " sha256 " + sha256 + (reason == null || reason.isBlank() ? "" : " reason: " + reason));
    }

    @Transactional
    public void send(UUID draftId) {
        int n = db.sql("insert into outbox(draft_id, submission_id, recipient, subject, body) select id, submission_id, recipient, subject, body from draft where id = :i on conflict do nothing")
                .param("i", draftId).update();
        if (n == 1) { Draft d = draft(draftId); audit.append(d.submissionId(), "workflow", "EMAIL_RELEASED", "v" + d.version() + " to " + d.recipient()); }
    }

    @Transactional
    public void refer(UUID draftId) {
        int n = db.sql("insert into referral(submission_id, draft_id, released_by, body) select submission_id, id, decided_by, body from draft where id = :i on conflict do nothing")
                .param("i", draftId).update();
        if (n == 1) { Draft d = draft(draftId); audit.append(d.submissionId(), d.decidedBy(), "FILE_RELEASED", "v" + d.version()); }
    }

    public List<Sent> sent(UUID submission) {
        return db.sql("select * from outbox where submission_id = :s order by sent_at").param("s", submission)
                .query((rs, i) -> sent(rs)).list();
    }

    /** The email of an approved draft, unless the mail server already took it or refused it. */
    public Optional<Sent> undelivered(UUID draftId) {
        return db.sql("select * from outbox where draft_id = :i and delivered_at is null").param("i", draftId).query((rs, i) -> sent(rs)).optional();
    }

    @Transactional
    public void delivered(UUID draftId, String problem) {
        db.sql("update outbox set delivered_at = case when cast(:p as text) is null then now() end, delivery_error = :p where draft_id = :i").param("p", problem).param("i", draftId).update();
        if (problem == null) audit.append(draft(draftId).submissionId(), "workflow", "EMAIL_DELIVERED", "to the mail server");
    }

    public Optional<Referral> referral(UUID submission) {
        return db.sql("select * from referral where submission_id = :s").param("s", submission)
                .query((rs, i) -> new Referral(rs.getString("released_by"), at(rs, "released_at"))).optional();
    }

    // ---- agent steps ------------------------------------------------------------------------------

    public void step(UUID submission, String agent, String model, int in, int out, long ms, String outcome) {
        db.sql("insert into agent_step(submission_id, agent, model, input_tokens, output_tokens, duration_ms, outcome) values (:s, :a, :m, :i, :o, :d, :x)")
                .param("s", submission).param("a", agent).param("m", model).param("i", in).param("o", out).param("d", ms)
                .param("x", outcome.length() > 300 ? outcome.substring(0, 300) : outcome).update();
    }

    public List<Step> steps(UUID submission) {
        return db.sql("select * from agent_step where submission_id = :s order by id").param("s", submission)
                .query((rs, i) -> new Step(rs.getString("agent"), rs.getString("model"), rs.getInt("input_tokens"), rs.getInt("output_tokens"),
                        rs.getLong("duration_ms"), rs.getString("outcome"), at(rs, "created_at"))).list();
    }

    // ---- mapping ----------------------------------------------------------------------------------

    private static Instant at(ResultSet rs, String c) throws SQLException { return rs.getObject(c, OffsetDateTime.class).toInstant(); }

    private static Sent sent(ResultSet rs) throws SQLException {
        OffsetDateTime d = rs.getObject("delivered_at", OffsetDateTime.class);
        return new Sent(rs.getString("recipient"), rs.getString("subject"), rs.getString("body"), at(rs, "sent_at"), d == null ? null : d.toInstant(), rs.getString("delivery_error"));
    }

    private static Row row(ResultSet rs) throws SQLException {
        return new Row(rs.getObject("id", UUID.class), rs.getString("reference"), rs.getString("broker_email"), rs.getString("broker_name"), rs.getString("subject"),
                Status.valueOf(rs.getString("status")), rs.getString("insured_name"), rs.getObject("effective_date", LocalDate.class),
                rs.getString("possible_duplicate_of"), at(rs, "created_at"), at(rs, "updated_at"));
    }

    private Doc doc(ResultSet rs) throws SQLException {
        return new Doc(rs.getObject("id", UUID.class), rs.getObject("submission_id", UUID.class), rs.getString("name"), DocKind.valueOf(rs.getString("kind")),
                rs.getInt("round"), json.readValue(rs.getString("pages"), new TypeReference<List<String>>() {}), json.readValue(rs.getString("flags"), new TypeReference<List<String>>() {}));
    }

    private static Draft draft(ResultSet rs) throws SQLException {
        return new Draft(rs.getObject("id", UUID.class), rs.getObject("submission_id", UUID.class), DraftKind.valueOf(rs.getString("kind")), rs.getInt("version"),
                rs.getString("recipient"), rs.getString("subject"), rs.getString("body"), rs.getString("sha256"), rs.getString("author"),
                rs.getString("status"), rs.getString("decided_by"), rs.getString("reason"));
    }
}
