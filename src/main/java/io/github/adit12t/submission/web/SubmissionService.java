package io.github.adit12t.submission.web;

import io.github.adit12t.submission.AppProperties;
import io.github.adit12t.submission.domain.Model.Doc;
import io.github.adit12t.submission.domain.Model.Draft;
import io.github.adit12t.submission.intake.EmailParser;
import io.github.adit12t.submission.intake.InboundEmail;
import io.github.adit12t.submission.store.AuditLog;
import io.github.adit12t.submission.store.SubmissionStore;
import io.github.adit12t.submission.store.SubmissionStore.Inbound;
import io.github.adit12t.submission.store.SubmissionStore.Row;
import io.github.adit12t.submission.workflow.SubmissionWorkflow;
import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowUpdateException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Connects the outside to the workflow. The REST API and the MCP server both use this class. */
@Service
public class SubmissionService {
    private static final Pattern REFERENCE = Pattern.compile("\\[(SUB-\\d{1,12})]");
    private final SubmissionStore store;
    private final EmailParser emails;
    private final WorkflowClient temporal;
    private final AppProperties props;
    private final AuditLog audit;

    public SubmissionService(SubmissionStore store, EmailParser emails, WorkflowClient temporal, AppProperties props, AuditLog audit) {
        this.store = store;
        this.emails = emails;
        this.temporal = temporal;
        this.props = props;
        this.audit = audit;
    }

    /** The caller must read the state again: someone else changed it first. */
    public static class ConflictException extends RuntimeException {
        public ConflictException(String m) { super(m); }
    }

    /** Takes one email. The Message-ID makes this safe to repeat, also after a crash between the two systems. */
    public Inbound receive(byte[] raw) {
        InboundEmail mail = emails.parse(raw);
        Inbound in = store.findInbound(mail.messageId()).orElse(null);
        if (in == null) {
            try {
                Optional<Row> open = openSubmission(mail);
                in = open.isPresent() ? store.reply(open.get(), mail.messageId(), raw)
                        : store.open(mail.messageId(), mail.from(), mail.fromName(), mail.subject(), raw);
            } catch (DuplicateKeyException e) {   // the same email arrived twice at the same moment
                in = store.findInbound(mail.messageId()).orElseThrow(() -> e);
            }
        }
        if (in.round() == 1) start(in);
        else tellWorkflow(in);
        return in;
    }

    private void tellWorkflow(Inbound in) {
        try {
            temporal.newUntypedWorkflowStub(SubmissionWorkflow.id(in.submissionId())).signal("brokerReplied", in.round());
        } catch (WorkflowNotFoundException e) {
            // The submission finished first. A copy of an old reply needs no work; a new reply must be visible to a person.
            if (in.created()) audit.append(in.submissionId(), "workflow", "REPLY_NOT_READ", "round " + in.round() + " arrived after the submission was finished");
        }
    }

    /** A reply counts only when the reference and the sender both match. Otherwise it is a new submission. */
    private Optional<Row> openSubmission(InboundEmail mail) {
        Matcher m = REFERENCE.matcher(mail.subject());
        return m.find() ? store.find(m.group(1)).filter(r -> r.status().open() && r.brokerEmail().equals(mail.from())) : Optional.empty();
    }

    private void start(Inbound in) {
        SubmissionWorkflow w = temporal.newWorkflowStub(SubmissionWorkflow.class, WorkflowOptions.newBuilder().setTaskQueue(SubmissionWorkflow.QUEUE)
                .setWorkflowId(SubmissionWorkflow.id(in.submissionId())).setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                .setWorkflowIdConflictPolicy(WorkflowIdConflictPolicy.WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING).build());
        try {
            WorkflowClient.start(w::run, in.submissionId(), new SubmissionWorkflow.Settings(props.broker().reminderAfter().toSeconds(), props.broker().maxReminders()));
        } catch (WorkflowExecutionAlreadyStarted e) {
            // the email was sent again after the submission was finished: nothing to do
        }
    }

    public Row get(String reference) {
        return store.find(reference).orElseThrow(() -> new NoSuchElementException("There is no submission " + reference));
    }

    /** The file as the broker sent it. A person needs it to check text that was read from a scan. */
    public InboundEmail.Attachment original(Row s, UUID document) {
        Doc d = store.documents(s.id()).stream().filter(x -> x.id().equals(document)).findFirst().orElseThrow(() -> new NoSuchElementException("There is no such document"));
        return emails.parse(store.raw(s.id(), d.round())).namedAttachments().stream().filter(a -> a.name().equals(d.name())).findFirst()
                .orElseThrow(() -> new NoSuchElementException("The email text has no file"));
    }

    public void decide(Row s, UUID draft, String sha256, boolean approve, String actor, String reason) {
        update(s, w -> { w.decide(new SubmissionWorkflow.Decision(draft, sha256, approve, actor, reason)); return null; });
    }

    public Draft edit(Row s, UUID draft, String sha256, String subject, String body, String actor) {
        if (subject == null || subject.isBlank() || subject.length() > 200 || subject.matches("(?s).*\\p{Cntrl}.*")) throw new IllegalArgumentException("the subject must have 1 to 200 characters on one line");
        if (body == null || body.isBlank() || body.length() > 10_000) throw new IllegalArgumentException("the body must have 1 to 10,000 characters");
        if (!subject.contains("[" + s.reference() + "]")) throw new IllegalArgumentException("the subject must contain [" + s.reference() + "], or the reply cannot be matched");
        return store.draft(update(s, w -> w.edit(new SubmissionWorkflow.Edit(draft, sha256, subject, body, actor))).id());
    }

    private <T> T update(Row s, java.util.function.Function<SubmissionWorkflow, T> f) {
        try {
            return f.apply(temporal.newWorkflowStub(SubmissionWorkflow.class, SubmissionWorkflow.id(s.id())));
        } catch (WorkflowUpdateException e) {
            throw new ConflictException("This draft cannot be used any more. Load the submission again.");
        } catch (WorkflowNotFoundException e) {
            throw new ConflictException("This submission is finished.");
        }
    }
}
