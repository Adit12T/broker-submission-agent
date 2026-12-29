package io.github.adit12t.submission.agent;

import io.github.adit12t.submission.domain.Model.*;
import io.github.adit12t.submission.rules.Checklist;
import io.github.adit12t.submission.rules.Values;

import java.util.stream.Collectors;

/** Writes the underwriter's file as Markdown. Each value has its source, so a person can check it in seconds. */
public final class UnderwriterFile {
    private UnderwriterFile() {}

    public static String render(String reference, String broker, String duplicateOf, Analysis a, Checklist checklist, String summary) {
        StringBuilder b = new StringBuilder();
        String name = a.value("insured_name") == null ? "Unknown insured" : a.value("insured_name");
        b.append("# Underwriter file: ").append(text(name)).append("\n\n");
        b.append("Reference ").append(reference).append(" | Broker ").append(text(broker)).append(" | Completeness ").append(a.completeness()).append("%\n\n");
        if (summary != null) b.append("## Summary (written by a model from the checked facts)\n\n").append(text(summary)).append("\n\n");
        b.append("## Appetite: ").append(a.appetite().decision()).append("\n\n");
        if (a.appetite().rules().isEmpty()) b.append("No rule matched.\n");
        a.appetite().rules().forEach(r -> b.append("- **").append(r.id()).append("** (").append(r.decision()).append("): ").append(r.text()).append('\n'));
        b.append("\nThis is a rule check, not a decision. A person decides.\n\n");
        if (duplicateOf != null) b.append("> **Possible duplicate:** ").append(duplicateOf).append(" has the same insured and effective date.\n\n");
        if (!a.flags().isEmpty()) {
            b.append("## Warnings about the documents\n\n");
            a.flags().forEach(f -> b.append("- ").append(text(f)).append('\n'));
            b.append('\n');
        }
        b.append("## Facts\n\n| Field | Value | Source | Quote |\n|---|---|---|---|\n");
        for (Fact f : a.facts()) {
            b.append("| ").append(f.label()).append(" | ").append(text(Values.display(checklist.field(f.field()).type(), f.value()))).append(" | ")
                    .append(f.evidence().stream().map(e -> text(e.document()) + " p." + e.page()).distinct().collect(Collectors.joining(", "))).append(" | ")
                    .append(text(f.evidence().getFirst().quote())).append(" |\n");
        }
        b.append("\n## Loss history\n\n");
        LossSummary l = a.losses();
        if (l == null) {
            b.append("No loss run.\n");
        } else {
            b.append("Policy years ").append(l.years().isEmpty() ? "unknown" : l.years().stream().map(String::valueOf).collect(Collectors.joining(", ")))
                    .append(" | Valued ").append(l.valued() == null ? "unknown" : l.valued()).append(" | ").append(l.claims()).append(" claims, ").append(l.open()).append(" open | Total incurred ")
                    .append(money(l.incurred())).append(" | Largest ").append(money(l.largest())).append("\n\n");
            if (l.claims() > 0) {
                b.append("| Date | Status | Paid | Reserved | Incurred | Source |\n|---|---|---|---|---|---|\n");
                l.runs().forEach(r -> r.claims().forEach(c -> b.append("| ").append(c.date()).append(" | ").append(c.status()).append(" | ").append(money(c.paid()))
                        .append(" | ").append(money(c.reserved())).append(" | ").append(money(c.incurred())).append(" | ").append(text(r.document())).append(" |\n")));
            }
        }
        b.append("\n## Open items\n\n");
        if (a.gaps().isEmpty()) b.append("None.\n");
        a.gaps().forEach(g -> b.append("- ").append(text(g.question())).append(" (").append(text(g.reason())).append(")\n"));
        if (!a.rejected().isEmpty()) {
            b.append("\n## Values that were not used\n\nThe evidence check rejected these values.\n\n");
            a.rejected().forEach(r -> b.append("- ").append(text(r.field())).append(" = ").append(text(r.value())).append(" in ").append(text(r.document())).append(": ").append(r.reason()).append('\n'));
        }
        return b.toString();
    }

    private static String money(java.math.BigDecimal n) { return String.format(java.util.Locale.US, "%,.0f", n); }

    /** Text from a document cannot add Markdown, links or table cells. */
    static String text(String s) {
        String t = s == null ? "" : s.replaceAll("[\\r\\n]+", " ").replaceAll("([\\\\`*_\\[\\]<>|#!])", "\\\\$1");
        return t.length() > 300 ? t.substring(0, 300) + "..." : t;
    }
}
