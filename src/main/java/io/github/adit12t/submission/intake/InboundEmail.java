package io.github.adit12t.submission.intake;

import java.util.List;

/** An email after parsing. The attachments are raw bytes: {@link DocumentReader} reads them later, inside the workflow. */
public record InboundEmail(String messageId, String from, String fromName, String subject, String body, List<Attachment> attachments,
                           List<String> flags) {
    public record Attachment(String name, byte[] content) {}

    public static class BadEmailException extends RuntimeException {
        public BadEmailException(String message) { super(message); }
    }
}
