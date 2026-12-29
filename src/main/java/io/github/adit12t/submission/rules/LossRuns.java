package io.github.adit12t.submission.rules;

import io.github.adit12t.submission.domain.Model.Claim;
import io.github.adit12t.submission.domain.Model.Doc;
import io.github.adit12t.submission.domain.Model.Evidence;
import io.github.adit12t.submission.domain.Model.LossRun;
import io.github.adit12t.submission.domain.Model.LossSummary;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the loss history as a table. Each claim row must hold a date, a status and amounts. */
public final class LossRuns {
    private LossRuns() {}

    private static final Pattern VALUED = Pattern.compile("(?:valu(?:ed|ation)|as of|evaluated|run date)[^\\n]{0,30}", Pattern.CASE_INSENSITIVE);
    private static final Pattern STATUS = Pattern.compile("\\b(open|closed|reopened|clsd|o|c)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TERM = Pattern.compile("(?:policy|term|period|year)[^\\n]*", Pattern.CASE_INSENSITIVE);
    private static final Pattern TOTAL = Pattern.compile("^[^\\n]*\\b(?:grand total|total incurred|totals?)\\b[^\\n]*$", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
    private static final Pattern AMOUNT = Pattern.compile("(?<![\\w/.-])\\$?(\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{2})?(?![\\w/-])");
    private static final Pattern YEAR_RANGE = Pattern.compile("\\b(20\\d{2})\\s?[-/]\\s?(20\\d{2}|\\d{2})\\b");

    public static LossRun read(Doc doc) {
        LocalDate valued = null;
        BigDecimal stated = null;
        TreeSet<Integer> years = new TreeSet<>();
        List<Claim> claims = new ArrayList<>();
        List<Evidence> evidence = new ArrayList<>();
        for (int p = 0; p < doc.pages().size(); p++) {
            for (String line : doc.pages().get(p).split("\\n")) {
                Matcher v = VALUED.matcher(line);
                if (valued == null && v.find() && Values.date(line.substring(v.start())) != null) {
                    valued = Values.date(line.substring(v.start()));
                    evidence.add(new Evidence(doc.id(), doc.name(), p + 1, line.strip()));
                    continue;
                }
                List<LocalDate> dates = Values.dates(line);
                Matcher status = STATUS.matcher(line);
                List<BigDecimal> amounts = amounts(line);
                if (TOTAL.matcher(line).find()) {
                    if (!amounts.isEmpty()) stated = amounts.getLast();   // the last total in the run is the grand total
                } else if (!dates.isEmpty() && status.find() && !amounts.isEmpty()) {
                    claims.add(claim(line, dates.getFirst(), status.group(1), amounts));
                    evidence.add(new Evidence(doc.id(), doc.name(), p + 1, line.strip()));
                } else if (oneYearApart(dates)) {
                    years.add(dates.getFirst().getYear());   // a line with two dates one year apart is a policy term
                } else if (TERM.matcher(line).find()) {
                    dates.stream().min(Comparator.naturalOrder()).ifPresent(d -> years.add(d.getYear()));
                    Matcher r = YEAR_RANGE.matcher(line);
                    while (dates.isEmpty() && r.find()) years.add(Integer.parseInt(r.group(1)));
                }
            }
        }
        return new LossRun(doc.name(), doc.id(), valued, List.copyOf(years), claims, stated, evidence);
    }

    private static boolean oneYearApart(List<LocalDate> d) {
        return d.size() >= 2 && Math.abs(java.time.temporal.ChronoUnit.DAYS.between(d.get(0).plusYears(1), d.get(1))) <= 3;
    }

    private static List<BigDecimal> amounts(String line) {
        List<BigDecimal> out = new ArrayList<>();
        String rest = line.replaceAll("\\d{1,2}/\\d{1,2}/\\d{2,4}|\\d{4}-\\d{2}-\\d{2}", " ").replaceAll("(?i)\\b[a-z]{1,5}-?\\d{3,}[-\\d]*\\b", " ");
        Matcher m = AMOUNT.matcher(rest);
        while (m.find()) out.add(new BigDecimal(m.group(1).replace(",", "")));
        return out;
    }

    private static Claim claim(String line, LocalDate date, String status, List<BigDecimal> a) {
        BigDecimal incurred = a.getLast();
        BigDecimal paid = a.size() >= 3 ? a.get(a.size() - 3) : a.getFirst();
        BigDecimal reserved = a.size() >= 3 ? a.get(a.size() - 2) : incurred.subtract(paid).max(BigDecimal.ZERO);
        String s = status.toLowerCase().startsWith("c") ? "CLOSED" : "OPEN";
        return new Claim(date, String.join(",", Values.lines(line)), s, paid, reserved, incurred);
    }

    public static LossSummary summarize(List<LossRun> runs) {
        if (runs.isEmpty()) return null;
        TreeSet<Integer> years = new TreeSet<>();
        runs.forEach(r -> years.addAll(r.years()));
        List<Claim> claims = runs.stream().flatMap(r -> r.claims().stream()).toList();
        // The oldest valuation date is the one that matters. A run without a date has no known age.
        LocalDate valued = runs.stream().anyMatch(r -> r.valued() == null) ? null
                : runs.stream().map(LossRun::valued).min(Comparator.naturalOrder()).orElse(null);
        return new LossSummary(List.copyOf(years), valued, claims.size(), (int) claims.stream().filter(c -> "OPEN".equals(c.status())).count(),
                claims.stream().map(Claim::incurred).reduce(BigDecimal.ZERO, BigDecimal::add),
                claims.stream().map(Claim::incurred).max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO), runs);
    }
}
