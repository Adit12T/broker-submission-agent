package io.github.adit12t.submission.agent;

import io.github.adit12t.submission.domain.Model.Candidate;
import io.github.adit12t.submission.domain.Model.Doc;
import io.github.adit12t.submission.rules.Checklist;
import io.github.adit12t.submission.rules.Checklist.Type;
import io.github.adit12t.submission.rules.Values;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The extractor without a model. It reads "label: value" lines and some common phrases. It is the free fallback and
 * the baseline that a model must beat.
 */
@Component
public class PatternExtractor {
    public static final String NAME = "pattern";
    private static final Map<String, String> LABELS = new LinkedHashMap<>();
    private static final Map<String, String> PHRASES = new LinkedHashMap<>();

    static {
        LABELS.put("insured_name", "(?:named )?insured(?: name)?|applicant(?: name)?|legal name|company name|account name");
        LABELS.put("mailing_address", "mailing address|address|hq address|head office");
        LABELS.put("state", "primary state|state|domicile state");
        LABELS.put("fein", "fein|federal (?:tax )?id|tax id|ein");
        LABELS.put("naics_code", "naics(?: code)?|industry code");
        LABELS.put("operations", "description of operations|operations|nature of business|business description");
        LABELS.put("years_in_business", "years in business|years in operation|time in business");
        LABELS.put("effective_date", "(?:proposed |requested )?effective(?: date)?|inception(?: date)?|renewal date");
        LABELS.put("lines_requested", "lines? (?:of coverage )?requested|coverages? (?:requested|needed)|lines? of business|lines? needed");
        LABELS.put("annual_revenue", "(?:gross |annual )?(?:revenue|sales|receipts)|gross annual (?:sales|receipts|revenue)|turnover");
        LABELS.put("subcontractor_cost", "(?:annual )?(?:subcontractor|subcontracted|sub) costs?|cost of sub(?:contractor)?s");
        LABELS.put("employee_count", "(?:number of |total )?employees|employee count|headcount|staff count");
        LABELS.put("annual_payroll", "(?:total |annual |estimated annual )*payroll|remuneration");
        LABELS.put("experience_mod", "experience mod(?:ification)?(?: factor)?|emr|e-?mod|x-?mod");
        LABELS.put("building_value", "(?:total )?building (?:value|limit)|replacement cost|tiv|total insured value");
        LABELS.put("construction_type", "construction(?: type)?");
        LABELS.put("year_built", "year built|built|year of construction");
        LABELS.put("sprinklered", "(?:fully )?sprinkler(?:ed|s)?|fire sprinklers");
        LABELS.put("vehicle_count", "(?:number of )?(?:vehicles|power units|trucks)|fleet size|vehicle count");

        PHRASES.put("employee_count", "\\b\\d[\\d,]* (?:full[- ]time )?(?:employees|staff|people on payroll)\\b");
        PHRASES.put("vehicle_count", "\\b\\d+ (?:vehicles|trucks|power units|vans)\\b");
        PHRASES.put("effective_date", "\\b(?:effective|incepting|renews? on|renewing)\\b[^.\\n]{0,40}");
        PHRASES.put("years_in_business", "\\b(?:established|founded|in business since|est\\.?)\\b[^.\\n]{0,12}\\d{4}|\\b\\d+ years in business\\b");
        PHRASES.put("annual_revenue", "\\b(?:revenue|sales|receipts) (?:of|are|is|at)\\b[^\\n;]{0,30}");
        PHRASES.put("annual_payroll", "\\bpayroll (?:of|is|at|runs)\\b[^\\n;]{0,30}");
        PHRASES.put("experience_mod", "\\b(?:emr|e-?mod|mod) (?:of|is|at)\\b[^\\n;]{0,12}");
        PHRASES.put("lines_requested", "\\b(?:quote|looking for|need|seeking|terms (?:on|for))\\b[^.\\n]{3,120}");
    }

    private final Checklist checklist;

    public PatternExtractor(Checklist checklist) { this.checklist = checklist; }

    public List<Candidate> extract(Doc doc) {
        Map<String, Candidate> found = new LinkedHashMap<>();
        for (int p = 0; p < doc.pages().size(); p++) {
            for (String line : doc.pages().get(p).split("\\n")) {
                for (var e : LABELS.entrySet()) {
                    if (found.containsKey(e.getKey())) continue;
                    Matcher m = Pattern.compile("(?:^|[|;,\\t]|\\s{2,})\\s*[-*•]?\\s*(?:" + e.getValue() + ")\\s*(?:[:=|]|\\s-\\s|\\s{2,}|\\.{3,})\\s*([^|;\\t]{1,240})", Pattern.CASE_INSENSITIVE).matcher(line);
                    if (m.find()) put(found, e.getKey(), m.group(1).strip(), p + 1, m.group().strip().replaceAll("^[|;,\\t]\\s*", ""));
                }
            }
            for (var e : PHRASES.entrySet()) {
                if (found.containsKey(e.getKey())) continue;
                Matcher m = Pattern.compile(e.getValue(), Pattern.CASE_INSENSITIVE).matcher(doc.pages().get(p));
                if (m.find()) put(found, e.getKey(), m.group(), p + 1, m.group());
            }
        }
        if (!found.containsKey("state") && found.containsKey("mailing_address")) {
            Candidate a = found.get("mailing_address");
            put(found, "state", a.value(), a.page(), a.quote());
        }
        return new ArrayList<>(found.values());
    }

    private void put(Map<String, Candidate> found, String field, String raw, int page, String quote) {
        Type type = checklist.field(field).type();
        String value = Values.normalize(type, raw);
        if (value != null) found.put(field, new Candidate(field, type == Type.TEXT ? raw : value, page, quote, NAME));
    }
}
