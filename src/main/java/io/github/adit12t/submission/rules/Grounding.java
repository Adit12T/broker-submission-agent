package io.github.adit12t.submission.rules;

import io.github.adit12t.submission.domain.Model.Candidate;
import io.github.adit12t.submission.domain.Model.Doc;
import io.github.adit12t.submission.domain.Model.Evidence;
import io.github.adit12t.submission.rules.Checklist.Field;
import io.github.adit12t.submission.rules.Checklist.Type;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * The rule against made-up values. A model must copy the words that show a value. This class then checks, without a
 * model, that the words are in the document and that the value is in the words. If not, the value is thrown away.
 */
public final class Grounding {
    private Grounding() {}

    private static final java.util.regex.Pattern SINCE = java.util.regex.Pattern.compile(
            "(?:since|established|founded|est\\.?|started|opened|incorporated)\\D{0,20}((?:18|19|20)\\d{2})\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** @param value the normal form, or null when the candidate was rejected for {@code problem} */
    public record Result(String value, Evidence evidence, String problem) {
        static Result reject(String problem) { return new Result(null, null, problem); }
    }

    public static Result check(Field field, Candidate c, Doc doc) {
        if (field == null) return Result.reject("unknown field");
        String quote = squash(c.quote());
        if (quote.length() < 2) return Result.reject("no quote");
        if (quote.length() > 600) return Result.reject("quote is too long");
        int page = pageWith(doc, quote, c.page());
        if (page == 0) return Result.reject("the quote is not in the document");
        String shown = c.quote().strip().replaceAll("\\s+", " ");
        if (quote.length() < 15) {   // "49" alone proves nothing: find its line, and refuse it when two lines have it
            List<String> lines = Arrays.stream(doc.pages().get(page - 1).split("\\n")).filter(l -> hasWord(squash(l), quote)).distinct().toList();
            if (lines.size() != 1) return Result.reject("the quote is too short to point to one place");
            if (lines.getFirst().length() <= 300) shown = lines.getFirst().strip().replaceAll("\\s+", " ");
        }
        String value = Values.normalize(field.type(), c.value());
        Integer age = "years_in_business".equals(field.name()) ? yearsSince(c.quote()) : null;
        if (age != null) value = age.toString();   // "established 2009": the code does the arithmetic, not the model
        if (value == null) return Result.reject("the value has the wrong type");
        if (field.type() == Type.TEXT && value.endsWith("?")) return Result.reject("a question is not a value");
        if (age == null && !supports(field.type(), value, c.quote())) return Result.reject("the quote does not show the value");
        if (!plausible(field.name(), value)) return Result.reject("the value is not plausible");
        return new Result(value, new Evidence(doc.id(), doc.name(), page, shown), null);
    }

    /** Models often add or drop the colon or the table bar between a label and its value. That is not a made-up quote. */
    private static String squash(String s) { return Values.fold(s).replaceAll("[:|*\\u2022]", " ").replaceAll("\\s+", " ").strip(); }

    private static boolean hasWord(String line, String quote) {
        int i = line.indexOf(quote);
        if (i < 0) return false;
        int end = i + quote.length();
        return (i == 0 || !Character.isLetterOrDigit(line.charAt(i - 1))) && (end == line.length() || !Character.isLetterOrDigit(line.charAt(end)));
    }

    private static Integer yearsSince(String quote) {
        var m = SINCE.matcher(quote);
        return m.find() ? LocalDate.now().getYear() - Integer.parseInt(m.group(1)) : null;
    }

    private static int pageWith(Doc doc, String quote, int hint) {
        if (hint >= 1 && hint <= doc.pages().size() && squash(doc.pages().get(hint - 1)).contains(quote)) return hint;
        for (int i = 0; i < doc.pages().size(); i++) if (squash(doc.pages().get(i)).contains(quote)) return i + 1;
        return 0;
    }

    static boolean supports(Type type, String value, String quote) {
        return switch (type) {
            case INTEGER, DECIMAL, MONEY -> Values.numbers(quote).stream().anyMatch(n -> n.compareTo(new BigDecimal(value)) == 0
                    || n.setScale(2, java.math.RoundingMode.HALF_UP).compareTo(new BigDecimal(value)) == 0)
                    || ("0".equals(value) && Values.fold(quote).matches("(?s).*\\b(none|nil|no sub\\w*)\\b.*"));
            case DATE -> Values.dates(quote).contains(LocalDate.parse(value));
            case TAX_ID, CODE -> quote.replaceAll("[^0-9]", "").contains(value.replaceAll("[^0-9]", ""));
            case STATE, CONSTRUCTION, BOOLEAN -> value.equals(Values.normalize(type, quote))
                    || (type == Type.STATE && Arrays.asList(quote.split("[^A-Za-z]+")).contains(value));
            case LINES -> Values.lines(quote).containsAll(Set.of(value.split(",")));
            case TEXT -> {
                Set<String> words = Set.copyOf(Arrays.asList(Values.fold(quote).replaceAll("[^a-z0-9 ]", " ").strip().split("\\s+")));
                yield Arrays.stream(Values.fold(value).replaceAll("[^a-z0-9 ]", " ").strip().split("\\s+")).allMatch(words::contains);
            }
        };
    }

    private static boolean plausible(String field, String value) {
        return switch (field) {
            case "year_built" -> between(value, 1800, LocalDate.now().getYear() + 2);
            case "years_in_business" -> between(value, 0, 250);
            case "experience_mod" -> new BigDecimal(value).compareTo(new BigDecimal("0.2")) >= 0 && new BigDecimal(value).compareTo(new BigDecimal("5")) <= 0;
            case "effective_date" -> between(value.substring(0, 4), 2015, LocalDate.now().getYear() + 3);
            default -> true;
        };
    }

    private static boolean between(String v, int low, int high) {
        BigDecimal n = new BigDecimal(v);
        return n.compareTo(BigDecimal.valueOf(low)) >= 0 && n.compareTo(BigDecimal.valueOf(high)) <= 0;
    }
}
