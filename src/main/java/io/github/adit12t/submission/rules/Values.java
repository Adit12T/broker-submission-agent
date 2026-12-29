package io.github.adit12t.submission.rules;

import io.github.adit12t.submission.rules.Checklist.Type;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns text into one normal form per type, so that "$4.2M" and "4,200,000" are the same value. */
public final class Values {
    private Values() {}

    private static final Pattern NUMBER = Pattern.compile(
            "(?<![\\w.,])\\$?\\s?(\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?|\\.\\d+)\\s?(k|m|mm|mil|million|thousand)?\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DATE = Pattern.compile(
            "\\b(\\d{4}-\\d{2}-\\d{2}|\\d{1,2}/\\d{1,2}/\\d{2,4}|(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\.? \\d{1,2},? \\d{4}|\\d{1,2} (?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]* \\d{4})\\b",
            Pattern.CASE_INSENSITIVE);
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            format("uuuu-MM-dd"), format("M/d/uuuu"), format("M/d/uu"), format("MMMM d uuuu"), format("MMM d uuuu"),
            format("d MMMM uuuu"), format("d MMM uuuu"));
    private static final Map<String, String> STATES = Map.ofEntries(
            Map.entry("arizona", "AZ"), Map.entry("california", "CA"), Map.entry("colorado", "CO"),
            Map.entry("florida", "FL"), Map.entry("georgia", "GA"), Map.entry("idaho", "ID"), Map.entry("illinois", "IL"),
            Map.entry("louisiana", "LA"), Map.entry("nevada", "NV"), Map.entry("new mexico", "NM"),
            Map.entry("new york", "NY"), Map.entry("ohio", "OH"), Map.entry("oregon", "OR"), Map.entry("texas", "TX"),
            Map.entry("utah", "UT"), Map.entry("washington", "WA"));
    private static final Set<String> STATE_CODES = Set.of(("AL AK AZ AR CA CO CT DE FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS "
            + "MO MT NE NV NH NJ NM NY NC ND OH OK OR PA RI SC SD TN TX UT VT VA WA WV WI WY DC").split(" "));
    private static final Map<String, Pattern> LINES = Map.of(
            "GL", Pattern.compile("general liab|\\bC?GL\\b", Pattern.CASE_INSENSITIVE),
            "PROPERTY", Pattern.compile("\\bproperty\\b|\\bbuildings? cover", Pattern.CASE_INSENSITIVE),
            "WC", Pattern.compile("work(?:ers|er's|ers')? ?comp|\\bWC\\b|workers.? compensation", Pattern.CASE_INSENSITIVE),
            "AUTO", Pattern.compile("\\bauto(?:mobile)?\\b|\\bBAP?\\b|\\bfleet\\b", Pattern.CASE_INSENSITIVE));

    private static DateTimeFormatter format(String pattern) {
        return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern)
                .toFormatter(Locale.US).withResolverStyle(ResolverStyle.STRICT);
    }

    /** Collapses white space and look-alike characters, so a quote can be compared with the source. */
    public static String fold(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s, Normalizer.Form.NFKC)
                .replaceAll("[\\u200B-\\u200F\\u2060\\uFEFF\\u00AD]", "")
                .replace('\u2019', '\'').replace('\u2018', '\'').replace('\u201C', '"').replace('\u201D', '"')
                .replace('\u2013', '-').replace('\u2014', '-')
                .replaceAll("\\s+", " ").strip().toLowerCase(Locale.ROOT);
    }

    /** Returns the normal form, or null when the text is not a value of this type. */
    public static String normalize(Type type, String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.strip();
        return switch (type) {
            case TEXT -> s.replaceAll("\\s+", " ").replaceAll("[.;,]+$", "");
            case STATE -> state(s);
            case TAX_ID -> first(Pattern.compile("(?<!\\d)(\\d{2}-?\\d{7})(?!\\d)"), s, v -> v.contains("-") ? v : v.substring(0, 2) + "-" + v.substring(2));
            case CODE -> first(Pattern.compile("(?<!\\d)(\\d{6})(?!\\d)"), s, v -> v);
            case INTEGER -> numbers(s).stream().filter(n -> n.stripTrailingZeros().scale() <= 0).findFirst().map(n -> n.toBigInteger().toString()).orElse(null);
            case DECIMAL -> numbers(s).stream().findFirst().map(n -> n.setScale(2, RoundingMode.HALF_UP).toPlainString()).orElse(null);
            case MONEY -> numbers(s).stream().findFirst().map(n -> n.setScale(0, RoundingMode.HALF_UP).toPlainString())
                    .orElse(fold(s).matches("(none|nil|no subs?.*|n/?a - none)") ? "0" : null);
            case DATE -> { LocalDate d = date(s); yield d == null ? null : d.toString(); }
            case LINES -> { Set<String> l = lines(s); yield l.isEmpty() ? null : String.join(",", l); }
            case CONSTRUCTION -> construction(s);
            case BOOLEAN -> bool(s);
        };
    }

    private static String first(Pattern p, String s, java.util.function.UnaryOperator<String> f) {
        Matcher m = p.matcher(s);
        return m.find() ? f.apply(m.group(1)) : null;
    }

    public static List<BigDecimal> numbers(String s) {
        List<BigDecimal> out = new ArrayList<>();
        Matcher m = NUMBER.matcher(s);
        while (m.find()) {
            BigDecimal n = new BigDecimal(m.group(1).replace(",", ""));
            String unit = m.group(2) == null ? "" : m.group(2).toLowerCase(Locale.ROOT);
            out.add(switch (unit) {
                case "k", "thousand" -> n.multiply(BigDecimal.valueOf(1_000));
                case "m", "mm", "mil", "million" -> n.multiply(BigDecimal.valueOf(1_000_000));
                default -> n;
            });
        }
        return out;
    }

    public static List<LocalDate> dates(String s) {
        List<LocalDate> out = new ArrayList<>();
        Matcher m = DATE.matcher(s);
        while (m.find()) {
            String text = m.group(1).contains("/") || m.group(1).matches("\\d{4}-.*") ? m.group(1)
                    : m.group(1).replaceAll("[.,]", "").replaceFirst("(?i)\\bSept\\b", "Sep");
            for (DateTimeFormatter f : DATE_FORMATS) {
                try { out.add(LocalDate.parse(text, f)); break; } catch (DateTimeException ignored) { /* try the next format */ }
            }
        }
        return out;
    }

    public static LocalDate date(String s) {
        List<LocalDate> d = dates(s);
        return d.isEmpty() ? null : d.getFirst();
    }

    private static String state(String s) {
        if (STATE_CODES.contains(s.toUpperCase(Locale.ROOT))) return s.toUpperCase(Locale.ROOT);
        String low = fold(s);
        for (var e : STATES.entrySet()) if (Pattern.compile("\\b" + e.getKey() + "\\b").matcher(low).find()) return e.getValue();
        Matcher m = Pattern.compile("\\b([A-Z]{2})\\b(?=\\s+\\d{5}|\\s*$|[,.;)])").matcher(s);
        while (m.find()) if (STATE_CODES.contains(m.group(1))) return m.group(1);
        return null;
    }

    public static Set<String> lines(String s) {
        Set<String> out = new TreeSet<>();
        Set<String> words = new java.util.HashSet<>(List.of(s.strip().split("[^A-Za-z]+")));
        for (String known : LINES.keySet()) if (words.contains(known) || LINES.get(known).matcher(s).find()) out.add(known);
        return out;
    }

    private static String construction(String s) {
        String low = fold(s).replace('_', ' ');
        if (low.contains("non combustible") || low.contains("non-combustible") || low.contains("noncombustible") || low.contains("steel") || low.contains("metal")) return "NON_COMBUSTIBLE";
        if (low.contains("fire resistive") || low.contains("fire-resistive") || low.contains("reinforced concrete")) return "FIRE_RESISTIVE";
        if (low.contains("masonry") || low.contains("brick") || low.contains("block")) return "MASONRY";
        if (low.contains("frame") || low.contains("wood")) return "FRAME";
        return null;
    }

    private static String bool(String s) {
        String low = fold(s);
        if (low.matches("(?s).*\\b(no|not|none|without|false|unsprinklered|non-sprinklered|never)\\b.*")) return "false";
        if (low.matches("(?s).*\\b(yes|true|fully|100%|sprinklered|installed|throughout|protected|wet)\\b.*")) return "true";
        return null;
    }

    /** The form that a person reads. */
    public static String display(Type type, String value) {
        return type == Type.MONEY ? String.format(Locale.US, "%,d", new BigDecimal(value).toBigInteger()) : value.replaceAll(",(?=\\S)", ", ");
    }

    /** True when two normal forms mean the same thing. Company suffixes and punctuation do not matter. */
    public static boolean same(Type type, String a, String b) {
        if (a.equals(b)) return true;
        if (type != Type.TEXT) return false;
        String x = loose(a), y = loose(b);
        return x.equals(y) || (Math.min(x.length(), y.length()) >= 8 && (x.contains(y) || y.contains(x)));
    }

    public static String loose(String s) {
        Set<String> words = new LinkedHashSet<>(List.of(fold(s).replaceAll("[^a-z0-9 ]", " ").strip().split("\\s+")));
        words.removeAll(Set.of("inc", "llc", "co", "corp", "ltd", "the", "company", "corporation", "incorporated"));
        return String.join(" ", words);
    }
}
