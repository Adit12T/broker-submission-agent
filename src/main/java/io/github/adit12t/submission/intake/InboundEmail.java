package io.github.adit12t.submission.intake;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** An email after parsing. The attachments are raw bytes: {@link DocumentReader} reads them later, inside the workflow. */
public record InboundEmail(String messageId, String from, String fromName, String subject, String body, List<Attachment> attachments,
                           List<String> flags) {
    /** Two attachments can have the same name. This list gives each one a name of its own, always in the same way. */
    public List<Attachment> namedAttachments() {
        Set<String> names = new HashSet<>();
        List<Attachment> out = new ArrayList<>();
        for (Attachment a : attachments) {
            String name = a.name();
            for (int n = 2; !names.add(name); n++) name = n + "-" + a.name();
            out.add(new Attachment(name, a.content()));
        }
        return out;
    }

    public record Attachment(String name, byte[] content) {}

    public static class BadEmailException extends RuntimeException {
        public BadEmailException(String message) { super(message); }
    }
}
