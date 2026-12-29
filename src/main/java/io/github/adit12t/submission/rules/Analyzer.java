package io.github.adit12t.submission.rules;

import io.github.adit12t.submission.domain.Model.*;
import io.github.adit12t.submission.rules.Checklist.Field;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Joins what the agents found into one analysis. Everything here is plain code and gives the same result every time. */
@Component
public class Analyzer {
    private final Checklist checklist;
    private final Appetites appetites;

    public Analyzer(Checklist checklist, Appetites appetites) {
        this.checklist = checklist;
        this.appetites = appetites;
    }

    public Analysis analyze(int version, List<Doc> docs, Map<UUID, List<Candidate>> candidates, List<LossRun> lossRuns) {
        List<Rejected> rejected = new ArrayList<>();
        Map<String, List<Fact>> found = new LinkedHashMap<>();
        for (Doc doc : docs) {
            for (Candidate c : candidates.getOrDefault(doc.id(), List.of())) {
                Field field = checklist.field(c.field());
                Grounding.Result r = Grounding.check(field, c, doc);
                if (r.problem() != null) {
                    rejected.add(new Rejected(c.field(), c.value(), doc.name(), r.problem()));
                } else {
                    add(found.computeIfAbsent(c.field(), k -> new ArrayList<>()), field,
                            new Fact(field.name(), field.label(), r.value(), c.foundBy(), doc.round(), List.of(r.evidence())));
                }
            }
        }
        List<Fact> facts = new ArrayList<>();
        List<Conflict> conflicts = new ArrayList<>();
        for (Field f : checklist.fields()) {
            List<Fact> all = found.getOrDefault(f.name(), List.of());
            if (all.isEmpty()) continue;
            // A later answer from the broker replaces what an earlier email said.
            int last = all.stream().mapToInt(Fact::round).max().orElseThrow();
            List<Fact> current = all.stream().filter(x -> x.round() == last).toList();
            if (current.size() == 1) facts.add(current.getFirst());
            else conflicts.add(new Conflict(f.name(), f.label(), current));
        }
        // The newest loss runs replace older ones; loss runs of one round are read together.
        Map<UUID, Integer> rounds = new HashMap<>();
        docs.forEach(d -> rounds.put(d.id(), d.round()));
        int lastRun = lossRuns.stream().mapToInt(r -> rounds.getOrDefault(r.docId(), 1)).max().orElse(0);
        LossSummary losses = LossRuns.summarize(lossRuns.stream().filter(r -> rounds.getOrDefault(r.docId(), 1) == lastRun).toList());

        Map<String, Fact> byName = new HashMap<>();
        facts.forEach(f -> byName.put(f.field(), f));
        List<Gap> gaps = gaps(docs, byName, conflicts, losses);
        Set<String> flags = new LinkedHashSet<>();
        docs.forEach(d -> d.flags().forEach(x -> flags.add(d.name() + ": " + x)));
        long needed = checklist.fields().stream().filter(f -> f.appliesTo(requested(byName))).count();
        long have = checklist.fields().stream().filter(f -> f.appliesTo(requested(byName)) && byName.containsKey(f.name())).count();
        return new Analysis(version, facts, conflicts, gaps, losses, appetites.decide(byName, losses), List.copyOf(flags), rejected,
                (int) (100 * have / Math.max(1, needed)));
    }

    /** Joins equal values from two documents into one fact with two pieces of evidence. */
    private static void add(List<Fact> list, Field field, Fact next) {
        for (int i = 0; i < list.size(); i++) {
            Fact old = list.get(i);
            if (old.round() == next.round() && Values.same(field.type(), old.value(), next.value())) {
                List<Evidence> both = new ArrayList<>(old.evidence());
                if (!both.contains(next.evidence().getFirst())) both.addAll(next.evidence());
                String value = old.value().length() >= next.value().length() ? old.value() : next.value();
                list.set(i, new Fact(old.field(), old.label(), value, old.foundBy(), old.round(), both));
                return;
            }
        }
        list.add(next);
    }

    static Set<String> requested(Map<String, Fact> facts) {
        return facts.containsKey("lines_requested") ? Set.of(facts.get("lines_requested").value().split(",")) : Set.of();
    }

    private List<Gap> gaps(List<Doc> docs, Map<String, Fact> facts, List<Conflict> conflicts, LossSummary losses) {
        List<Gap> gaps = new ArrayList<>();
        for (Conflict c : conflicts) {
            String values = String.join(" or ", c.values().stream().map(v -> Values.display(checklist.field(c.field()).type(), v.value()) + " (" + v.evidence().getFirst().document() + ")").toList());
            gaps.add(new Gap("CONFLICT", c.field(), true, c.label() + ": which value is correct, " + values + "?", "Two documents give different values."));
        }
        for (Field f : checklist.fields()) {
            boolean conflict = conflicts.stream().anyMatch(c -> c.field().equals(f.name()));
            if (f.appliesTo(requested(facts)) && !facts.containsKey(f.name()) && !conflict) {
                gaps.add(new Gap("MISSING_FIELD", f.name(), true, f.question(), "No document gives this value."));
            }
        }
        LocalDate effective = facts.containsKey("effective_date") ? LocalDate.parse(facts.get("effective_date").value()) : null;
        if (losses == null) {
            gaps.add(new Gap("LOSS_RUN_MISSING", null, true, "Please send loss runs for the last " + checklist.lossYears()
                    + " policy years from each carrier.", "There is no loss run in the submission."));
        } else {
            if (effective != null) {
                List<String> absent = new ArrayList<>();
                for (int n = checklist.lossYears(); n >= 1; n--) if (!losses.years().contains(effective.getYear() - n)) absent.add(String.valueOf(effective.getYear() - n));
                if (!absent.isEmpty()) gaps.add(new Gap("LOSS_YEARS_MISSING", null, true, "Please send loss runs for the policy years that start in "
                        + String.join(", ", absent) + ".", "The loss history does not cover " + checklist.lossYears() + " years."));
            }
            if (losses.valued() == null) {
                gaps.add(new Gap("LOSS_RUN_UNDATED", null, true, "What is the valuation date of the loss runs?", "A loss run has no valuation date."));
            } else if (effective != null && ChronoUnit.DAYS.between(losses.valued(), effective) > checklist.maxValuationAgeDays()) {
                gaps.add(new Gap("LOSS_RUN_OLD", null, true, "Please send loss runs that are valued within " + checklist.maxValuationAgeDays()
                        + " days of the effective date.", "The loss runs are valued " + losses.valued() + "."));
            }
            for (LossRun r : losses.runs()) {
                var sum = r.claims().stream().map(Claim::incurred).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
                if (r.statedTotal() != null && sum.compareTo(r.statedTotal()) != 0) {
                    gaps.add(new Gap("LOSS_TOTAL_MISMATCH", null, true, "The claims in " + r.document() + " add up to " + sum.toPlainString()
                            + ", but the stated total is " + r.statedTotal().toPlainString() + ". Which is correct?", "The claim rows do not add up to the total."));
                }
            }
        }
        for (Doc d : docs) {
            if (d.kind() == DocKind.UNREADABLE) gaps.add(new Gap("UNREADABLE_DOCUMENT", null, true, "We could not read " + d.name()
                    + ". Please send it as a PDF with text, or as a CSV file.", String.join("; ", d.flags())));
        }
        gaps.sort(Comparator.comparing((Gap g) -> !g.blocking()));
        return gaps;
    }
}
