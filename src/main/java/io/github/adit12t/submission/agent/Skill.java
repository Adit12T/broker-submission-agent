package io.github.adit12t.submission.agent;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Loads the Agent Skill in stages: the instructions first, and a reference file only when an agent asks for it. */
@Component
public class Skill {
    private static final String ROOT = "skills/submission-triage/";
    private static final Map<String, String> REFERENCES = Map.of("checklist", "references/checklist.json",
            "appetite", "references/appetite.json", "synonyms", "references/synonyms.md");
    private final String instructions;

    public Skill() throws IOException {
        String file = read("SKILL.md");
        this.instructions = file.substring(file.indexOf("\n---", 3) + 4).strip();
    }

    public String instructions() { return instructions; }

    public String reference(String name) {
        String path = REFERENCES.get(name);
        if (path == null) return "Unknown reference. Use one of: " + String.join(", ", REFERENCES.keySet().stream().sorted().toList());
        try {
            return read(path);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String read(String path) throws IOException {
        try (var in = new ClassPathResource(ROOT + path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
