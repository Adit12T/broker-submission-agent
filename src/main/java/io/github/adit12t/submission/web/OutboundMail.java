package io.github.adit12t.submission.web;

import io.github.adit12t.submission.AppProperties;
import io.github.adit12t.submission.store.SubmissionStore;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Gives an approved email from the outbox to the mail server. Without MAIL_HOST the email stays in the outbox. */
@Component
public class OutboundMail {
    private final JavaMailSender sender;
    private final SubmissionStore store;
    private final AppProperties props;

    public OutboundMail(ObjectProvider<JavaMailSender> sender, @Value("${spring.mail.host:}") String host, SubmissionStore store, AppProperties props) {
        this.sender = host.isBlank() ? null : sender.getIfAvailable();
        this.store = store;
        this.props = props;
    }

    public boolean connected() { return sender != null; }

    /**
     * Safe to repeat. If the service stops between the answer of the mail server and the note in the database, the email
     * goes out a second time with the same Message-ID, so that the receiving system can drop the copy.
     */
    public void deliver(UUID draftId) {
        if (sender == null) return;
        var mail = store.undelivered(draftId).orElse(null);
        if (mail == null) return;
        try {
            sender.send(message(draftId, mail));
            store.delivered(draftId, null);
        } catch (MailException | MessagingException e) {
            boolean refused = refusedForever(e);
            store.delivered(draftId, refused ? "The mail server refused this email." : "The mail server is not available. The service tries again.");
            if (!refused) throw new IllegalArgumentException("mail server not available", e);   // Temporal runs the step again
        }
    }

    private MimeMessage message(UUID draftId, SubmissionStore.Sent mail) throws MessagingException {
        MimeMessage m = new MimeMessage(sender.createMimeMessage().getSession()) {
            @Override
            protected void updateMessageID() throws MessagingException { setHeader("Message-ID", "<" + draftId + "@" + props.mailbox().replaceAll(".*@", "") + ">"); }
        };
        MimeMessageHelper h = new MimeMessageHelper(m, false, "UTF-8");
        h.setFrom(props.mailbox());
        h.setTo(mail.recipient());
        h.setSubject(mail.subject());
        h.setText(mail.body(), false);
        return m;
    }

    /** A 5xx answer is final. Everything else can be better later. */
    static boolean refusedForever(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof MailSendException s) for (Exception x : s.getMessageExceptions()) if (refusedForever(x)) return true;
            for (Exception m = t instanceof MessagingException x ? x : null; m != null; m = m instanceof MessagingException y ? y.getNextException() : null) {
                if (m instanceof SMTPSendFailedException f && f.getReturnCode() >= 500) return true;
                if (m instanceof SMTPAddressFailedException f && f.getReturnCode() >= 500) return true;
            }
        }
        return false;
    }
}
