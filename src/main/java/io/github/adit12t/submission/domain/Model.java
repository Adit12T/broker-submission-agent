package io.github.adit12t.submission.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The data that moves between the steps. Records only, so every step is easy to test. */
public final class Model {
    private Model() {}

    public enum Status {
        READING, AWAITING_EMAIL_APPROVAL, WAITING_FOR_BROKER, AWAITING_FILE_APPROVAL, REFERRED, CLOSED, FAILED;

        public boolean open() {
            return this != REFERRED && this != CLOSED && this != FAILED;
        }
    }

    public enum DocKind { EMAIL, APPLICATION, LOSS_RUN, UNREADABLE }

    /** @param round 1 for the first email, 2 for the broker's first reply, and so on. */
    public record Doc(UUID id, UUID submissionId, String name, DocKind kind, int round, List<String> pages, List<String> flags) {}

    public record Evidence(UUID docId, String document, int page, String quote) {}

    /** A value that an extractor proposes. Nothing trusts it until {@code Grounding} has checked the quote. */
    public record Candidate(String field, String value, int page, String quote, String foundBy) {}

    public record Fact(String field, String label, String value, String foundBy, int round, List<Evidence> evidence) {}

    public record Conflict(String field, String label, List<Fact> values) {}

    public record Rejected(String field, String value, String document, String reason) {}

    /** @param blocking the file is not complete until the broker answers */
    public record Gap(String code, String field, boolean blocking, String question, String reason) {}

    public record Claim(LocalDate date, String line, String status, BigDecimal paid, BigDecimal reserved, BigDecimal incurred) {}

    public record LossRun(String document, UUID docId, LocalDate valued, List<Integer> years, List<Claim> claims,
                          BigDecimal statedTotal, List<Evidence> evidence) {}

    public record LossSummary(List<Integer> years, LocalDate valued, int claims, int open, BigDecimal incurred,
                              BigDecimal largest, List<LossRun> runs) {}

    public enum Decision { IN, REFER, OUT, UNDETERMINED }

    public record RuleHit(String id, Decision decision, String text) {}

    public record Appetite(Decision decision, List<RuleHit> rules) {}

    public record Analysis(int version, List<Fact> facts, List<Conflict> conflicts, List<Gap> gaps, LossSummary losses,
                           Appetite appetite, List<String> flags, List<Rejected> rejected, int completeness) {

        public Fact fact(String field) {
            return facts.stream().filter(f -> f.field().equals(field)).findFirst().orElse(null);
        }

        public String value(String field) {
            Fact f = fact(field);
            return f == null ? null : f.value();
        }

        public List<Gap> blockingGaps() {
            return gaps.stream().filter(Gap::blocking).toList();
        }
    }

    public enum DraftKind { BROKER_EMAIL, UNDERWRITER_FILE }

    public record Draft(UUID id, UUID submissionId, DraftKind kind, int version, String recipient, String subject,
                        String body, String sha256, String author, String status, String decidedBy, String reason) {}
}
