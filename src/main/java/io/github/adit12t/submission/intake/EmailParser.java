package io.github.adit12t.submission.intake;

import io.github.adit12t.submission.AppProperties;
import io.github.adit12t.submission.intake.InboundEmail.Attachment;
import io.github.adit12t.submission.intake.InboundEmail.BadEmailException;
import jakarta.mail.BodyPart;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

@Component
public class EmailParser {
    private static final int MAX_DEPTH = 8;
    private final AppProperties props;

    public EmailParser(AppProperties props) { this.props = props; }

    public InboundEmail parse(byte[] raw) {
        if (raw.length == 0) throw new BadEmailException("the message is empty");
        if (raw.length > props.limits().maxMessageBytes()) throw new BadEmailException("the message is too large");
        try {
            MimeMessage m = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
            if (m.getFrom() == null || m.getFrom().length != 1 || !(m.getFrom()[0] instanceof InternetAddress from)
                    || from.getAddress() == null || !from.getAddress().matches("[^@\\s]{1,64}@[A-Za-z0-9.-]{1,190}")) {
                throw new BadEmailException("the message needs exactly one valid From address");
            }
            String id = m.getMessageID();
            if (id == null || id.isBlank() || id.length() > 300) throw new BadEmailException("the message has no usable Message-ID");
            StringBuilder text = new StringBuilder();
            StringBuilder html = new StringBuilder();
            List<Attachment> files = new ArrayList<>();
            List<String> flags = new ArrayList<>();
            walk(m, text, html, files, 0);
            String body = text.toString();
            if (!html.isEmpty()) {
                Document doc = Jsoup.parse(html.toString());
                var hidden = doc.select("[hidden], [style~=(?i)display\\s*:\\s*none], [style~=(?i)visibility\\s*:\\s*hidden], [style~=(?i)font-size\\s*:\\s*[01](px|pt|;|$)]");
                if (!hidden.isEmpty()) {
                    flags.add("hidden text was removed");
                    hidden.remove();
                }
                doc.select("script, style").remove();
                if (body.isBlank()) body = doc.wholeText();
            }
            String subject = m.getSubject() == null ? "(no subject)" : clean(m.getSubject());
            return new InboundEmail(id, from.getAddress().toLowerCase(Locale.ROOT), from.getPersonal() == null ? "" : clean(from.getPersonal()),
                    subject, body, files, flags);
        } catch (MessagingException | IOException e) {
            throw new BadEmailException("the message is not a valid email");
        }
    }

    private void walk(Part part, StringBuilder text, StringBuilder html, List<Attachment> files, int depth) throws MessagingException, IOException {
        if (depth > MAX_DEPTH) throw new BadEmailException("the message has too many nested parts");
        boolean attached = part.getFileName() != null || Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition());
        if (!attached && part.isMimeType("multipart/*")) {
            Multipart mp = (Multipart) part.getContent();
            for (int i = 0; i < mp.getCount(); i++) {
                BodyPart b = mp.getBodyPart(i);
                walk(b, text, html, files, depth + 1);
            }
        } else if (!attached && part.isMimeType("text/plain")) {
            text.append(part.getContent()).append('\n');
        } else if (!attached && part.isMimeType("text/html")) {
            html.append(part.getContent());
        } else {
            if (files.size() >= props.limits().maxAttachments()) throw new BadEmailException("the message has too many attachments");
            String name = part.getFileName() == null ? "attachment-" + (files.size() + 1) : jakarta.mail.internet.MimeUtility.decodeText(part.getFileName());
            files.add(new Attachment(safeName(name), part.getInputStream().readAllBytes()));
        }
    }

    private static String clean(String s) {
        String c = s.replaceAll("\\p{Cntrl}", " ").strip();
        return c.length() > 200 ? c.substring(0, 200) : c;
    }

    static String safeName(String s) {
        String n = s.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ -]", "_").strip();
        if (n.isEmpty() || n.startsWith(".")) n = "file" + n;
        return n.length() > 100 ? n.substring(n.length() - 100) : n;
    }
}
