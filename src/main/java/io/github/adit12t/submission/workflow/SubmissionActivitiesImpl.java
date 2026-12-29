package io.github.adit12t.submission.workflow;

import io.github.adit12t.submission.agent.SubAgents;
import io.github.adit12t.submission.agent.UnderwriterFile;
import io.github.adit12t.submission.domain.Model.*;
import io.github.adit12t.submission.intake.DocumentReader;
import io.github.adit12t.submission.intake.EmailParser;
import io.github.adit12t.submission.intake.InboundEmail;
import io.github.adit12t.submission.rules.Analyzer;
import io.github.adit12t.submission.rules.Checklist;
import io.github.adit12t.submission.rules.LossRuns;
import io.github.adit12t.submission.store.SubmissionStore;
import io.github.adit12t.submission.workflow.SubmissionWorkflow.DraftRef;
import io.temporal.activity.Activity;
import io.temporal.spring.boot.ActivityImpl;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** The steps that touch the outside: files, the model and the database. Temporal can run each one again without harm. */
@Component
@ActivityImpl(taskQueues = SubmissionWorkflow.QUEUE)
public class SubmissionActivitiesImpl implements SubmissionActivities {
    private static final ScheduledExecutorService BEATS = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("heartbeat").factory());
    private final SubmissionStore store;
    private final EmailParser emails;
    private final DocumentReader reader;
    private final SubAgents agents;
    private final Analyzer analyzer;
    private final Checklist checklist;

    public SubmissionActivitiesImpl(SubmissionStore store, EmailParser emails, DocumentReader reader, SubAgents agents, Analyzer analyzer, Checklist checklist) {
        this.store = store;
        this.emails = emails;
        this.reader = reader;
        this.agents = agents;
        this.analyzer = analyzer;
        this.checklist = checklist;
    }

    @Override
    public List<UUID> readDocuments(UUID submission, int round) { return alive(() -> doReadDocuments(submission, round)); }

    private List<UUID> doReadDocuments(UUID submission, int round) {
        InboundEmail mail = emails.parse(store.raw(submission, round));
        List<Doc> docs = new ArrayList<>();
        docs.add(reader.readBody(submission, round, mail));
        Set<String> names = new HashSet<>();
        for (InboundEmail.Attachment a : mail.attachments()) {
            String name = a.name();
            for (int n = 2; !names.add(name); n++) name = n + "-" + a.name();   // two attachments can have the same name
            docs.add(reader.read(submission, round, name, a.content()));
        }
        store.saveDocuments(submission, round, docs);
        return docs.stream().filter(d -> d.kind() != DocKind.UNREADABLE).map(Doc::id).toList();
    }

    @Override
    public void extract(UUID document) { alive(() -> { doExtract(document); return null; }); }

    private void doExtract(UUID document) {
        Doc doc = store.document(document);
        if (doc.kind() == DocKind.LOSS_RUN) store.saveExtraction(document, List.of(), LossRuns.read(doc));
        else store.saveExtraction(document, agents.extract(doc), null);
    }

    @Override
    public int analyze(UUID submission, int version, boolean investigate) { return alive(() -> doAnalyze(submission, version, investigate)); }

    private int doAnalyze(UUID submission, int version, boolean investigate) {
        List<Doc> docs = store.documents(submission);
        Map<UUID, List<Candidate>> found = new HashMap<>();
        docs.forEach(d -> found.put(d.id(), store.extraction(d.id())));
        Analysis a = analyzer.analyze(version, docs, found, store.lossRuns(submission));
        if (investigate) {
            List<Doc> readable = docs.stream().filter(d -> d.kind() != DocKind.UNREADABLE && d.kind() != DocKind.LOSS_RUN).toList();
            List<SubAgents.Hit> more = agents.investigate(submission, readable, a.gaps());
            if (!more.isEmpty()) {
                for (SubAgents.Hit h : more) {
                    List<Candidate> list = new ArrayList<>(found.get(h.docId()));
                    list.add(h.candidate());
                    found.put(h.docId(), list);
                    store.saveExtraction(h.docId(), list, null);
                }
                a = analyzer.analyze(version, docs, found, store.lossRuns(submission));
            }
        }
        store.saveAnalysis(submission, a);
        return a.blockingGaps().size();
    }

    @Override
    public DraftRef draftEmail(UUID submission, boolean reminder) { return alive(() -> doDraftEmail(submission, reminder)); }

    private DraftRef doDraftEmail(UUID submission, boolean reminder) {
        var s = store.get(submission);
        var e = agents.brokerEmail(submission, s.reference(), s.brokerName(), store.analysis(submission).orElseThrow(), reminder);
        // The address comes from the first email, never from the text of a document.
        return ref(store.saveDraft(submission, DraftKind.BROKER_EMAIL, s.brokerEmail(), e.subject(), e.body(), "agent:" + e.author()));
    }

    @Override
    public DraftRef prepareFile(UUID submission) { return alive(() -> doPrepareFile(submission)); }

    private DraftRef doPrepareFile(UUID submission) {
        var s = store.get(submission);
        Analysis a = store.analysis(submission).orElseThrow();
        String body = UnderwriterFile.render(s.reference(), s.brokerEmail(), s.possibleDuplicateOf(), a, checklist, agents.summary(submission, a));
        return ref(store.saveDraft(submission, DraftKind.UNDERWRITER_FILE, "underwriting-queue", "Underwriter file " + s.reference(), body, "agent:file"));
    }

    @Override
    public DraftRef saveEdit(UUID submission, SubmissionWorkflow.Edit e) {
        Draft old = store.draft(e.draftId());
        return ref(store.saveDraft(submission, old.kind(), old.recipient(), e.subject(), e.body(), e.actor()));
    }

    @Override
    public void recordDecision(SubmissionWorkflow.Decision d) { store.decide(d.draftId(), d.sha256(), d.approve(), d.actor(), d.reason()); }

    @Override
    public void sendEmail(UUID draft) { store.send(draft); }

    @Override
    public void releaseFile(UUID draft) { store.refer(draft); }

    @Override
    public void withdrawDraft(UUID submission) { store.supersede(submission); }

    @Override
    public void setStatus(UUID submission, Status status) { store.status(submission, status); }

    /** Tells Temporal every few seconds that this step is alive, while a slow model call blocks the step itself. */
    private static <T> T alive(Supplier<T> work) {
        var context = Activity.getExecutionContext();
        var beat = BEATS.scheduleAtFixedRate(() -> {
            try { context.heartbeat(null); } catch (RuntimeException e) { /* the step was cancelled or timed out; its result will be ignored */ }
        }, 5, 5, TimeUnit.SECONDS);
        try {
            return work.get();
        } finally {
            beat.cancel(false);
        }
    }

    private static DraftRef ref(Draft d) { return new DraftRef(d.id(), d.sha256(), d.kind() == DraftKind.BROKER_EMAIL); }
}
