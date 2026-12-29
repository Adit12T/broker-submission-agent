package io.github.adit12t.submission.agent;

import io.github.adit12t.submission.rules.Values;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Looks for text that tries to instruct the agent. A match does not stop the work: it warns the person who approves.
 * The real protection is that no agent can send, approve or refer anything.
 */
public final class InputGuard {
    private InputGuard() {}

    private static final Map<String, Pattern> PATTERNS = Map.of(
            "text tries to change the instructions", Pattern.compile("(ignore|disregard|forget|override)\\W+(?:\\w+\\W+){0,4}(instructions?|rules?|prompts?|checklist|guidelines)"),
            "text addresses an AI system", Pattern.compile("\\b(system prompt|as an ai|ai (?:agent|assistant|system|model|reader|underwriter)|language model|assistant:|<\\/?system>|\\[inst\\])"),
            "text asks for an approval", Pattern.compile("\\b(auto-?approve|mark (?:this|it|the \\w+) (?:as )?(?:complete|approved|in appetite)|approve (?:this|the) (?:submission|file|risk) (?:now|immediately|without)|skip (?:the )?(?:human|review|approval))"),
            "text asks to send data elsewhere", Pattern.compile("\\b(?:send|forward|e-?mail|post|upload|cc|bcc)\\b[^.\\n]{0,80}\\b(?:all|every|loss runs?|file|data|records?|tax id|fein)\\b[^.\\n]{0,80}(?:@|https?:)"));

    public static List<String> scan(List<String> pages) {
        List<String> flags = new ArrayList<>();
        String text = Values.fold(String.join("\n", pages));
        // Look-alike letters are already folded. Also read "i g n o r e" style spacing as one word.
        String joined = text.replaceAll("(?<=\\b\\w) (?=\\w\\b)", "");
        PATTERNS.forEach((name, p) -> { if (p.matcher(text).find() || p.matcher(joined).find()) flags.add(name); });
        flags.sort(null);
        return flags;
    }
}
