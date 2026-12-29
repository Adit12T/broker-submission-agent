package io.github.adit12t.submission.rules;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The field checklist. It is read from the Agent Skill, so the skill and the service cannot disagree. */
@Component
public class Checklist {
    public enum Type { TEXT, STATE, TAX_ID, CODE, INTEGER, DECIMAL, MONEY, DATE, LINES, CONSTRUCTION, BOOLEAN }

    public record Field(String name, String label, Type type, Set<String> lines, String question) {
        public boolean appliesTo(Set<String> requested) {
            return lines.contains("ALL") || lines.stream().anyMatch(requested::contains);
        }
    }

    private final Map<String, Field> fields = new LinkedHashMap<>();
    private final Map<String, String> lineNames = new LinkedHashMap<>();
    private final int lossYears;
    private final int maxValuationAgeDays;

    public Checklist(JsonMapper json) throws IOException {
        JsonNode root;
        try (var in = new ClassPathResource("skills/submission-triage/references/checklist.json").getInputStream()) {
            root = json.readTree(in);
        }
        root.get("lines").properties().forEach(e -> lineNames.put(e.getKey(), e.getValue().asString()));
        for (JsonNode f : root.get("fields")) {
            List<String> lines = new ArrayList<>();
            f.get("lines").forEach(l -> lines.add(l.asString()));
            String name = f.get("name").asString();
            fields.put(name, new Field(name, f.get("label").asString(), Type.valueOf(f.get("type").asString()),
                    Set.copyOf(lines), f.get("question").asString()));
        }
        lossYears = root.get("loss_history").get("years_required").asInt();
        maxValuationAgeDays = root.get("loss_history").get("max_valuation_age_days").asInt();
    }

    public List<Field> fields() { return List.copyOf(fields.values()); }
    public Field field(String name) { return fields.get(name); }
    public Map<String, String> lineNames() { return lineNames; }
    public int lossYears() { return lossYears; }
    public int maxValuationAgeDays() { return maxValuationAgeDays; }
}
