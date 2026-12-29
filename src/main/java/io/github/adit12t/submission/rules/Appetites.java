package io.github.adit12t.submission.rules;

import io.github.adit12t.submission.domain.Model.Appetite;
import io.github.adit12t.submission.domain.Model.Decision;
import io.github.adit12t.submission.domain.Model.Fact;
import io.github.adit12t.submission.domain.Model.LossSummary;
import io.github.adit12t.submission.domain.Model.RuleHit;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Compares the risk with the carrier's appetite. Plain rules: a model never decides this. */
@Component
public class Appetites {
    private final JsonNode root;

    public Appetites(JsonMapper json) throws IOException {
        try (var in = new ClassPathResource("skills/submission-triage/references/appetite.json").getInputStream()) {
            root = json.readTree(in);
        }
    }

    public Appetite decide(Map<String, Fact> facts, LossSummary losses) {
        List<RuleHit> hits = new ArrayList<>();
        for (JsonNode r : root.get("rules")) {
            if (matches(r, facts, losses)) {
                hits.add(new RuleHit(r.get("id").asString(), Decision.valueOf(r.get("decision").asString()), r.get("text").asString()));
            }
        }
        Decision d = Decision.IN;
        if (hits.stream().anyMatch(h -> h.decision() == Decision.OUT)) d = Decision.OUT;
        else if (!facts.containsKey("state") || !facts.containsKey("naics_code")) d = Decision.UNDETERMINED;
        else if (!hits.isEmpty()) d = Decision.REFER;
        return new Appetite(d, hits);
    }

    private boolean matches(JsonNode r, Map<String, Fact> facts, LossSummary losses) {
        return switch (r.get("kind").asString()) {
            case "state_not_allowed" -> {
                String state = value(facts, "state");
                boolean allowed = false;
                for (JsonNode s : root.get("allowed_states")) allowed |= s.asString().equals(state);
                yield state != null && !allowed;
            }
            case "naics_prefix" -> {
                String code = value(facts, "naics_code");
                boolean hit = false;
                for (JsonNode v : r.get("values")) hit |= code != null && code.startsWith(v.asString());
                yield hit;
            }
            case "field_above" -> compare(facts, r) > 0;
            case "field_below" -> compare(facts, r) < 0;
            case "claims_at_least" -> losses != null && losses.claims() >= r.get("value").asInt();
            case "largest_claim_above" -> losses != null && losses.largest().compareTo(new BigDecimal(r.get("value").asString())) > 0;
            case "old_frame_unsprinklered" -> "FRAME".equals(value(facts, "construction_type")) && "false".equals(value(facts, "sprinklered"))
                    && value(facts, "year_built") != null && Integer.parseInt(value(facts, "year_built")) < r.get("value").asInt();
            default -> throw new IllegalStateException("unknown rule kind " + r.get("kind").asString());
        };
    }

    private static int compare(Map<String, Fact> facts, JsonNode r) {
        String v = value(facts, r.get("field").asString());
        return v == null ? 0 : new BigDecimal(v).compareTo(new BigDecimal(r.get("value").asString()));
    }

    private static String value(Map<String, Fact> facts, String f) {
        return facts.containsKey(f) ? facts.get(f).value() : null;
    }
}
