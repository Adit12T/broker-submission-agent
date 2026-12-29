package io.github.adit12t.submission.workflow;

import io.github.adit12t.submission.domain.Model.Status;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Async;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@WorkflowImpl(taskQueues = SubmissionWorkflow.QUEUE)
public class SubmissionWorkflowImpl implements SubmissionWorkflow {
    private final SubmissionActivities quick = Workflow.newActivityStub(SubmissionActivities.class, ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(30))
            .setRetryOptions(RetryOptions.newBuilder().setMaximumInterval(Duration.ofSeconds(30))
                    .setDoNotRetry(IllegalStateException.class.getName()).build()).build());
    /** Reading and model work can be slow. It gets few retries, because each retry can cost money. */
    private final SubmissionActivities slow = Workflow.newActivityStub(SubmissionActivities.class, ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofMinutes(15))
            .setHeartbeatTimeout(Duration.ofSeconds(20))   // without this, a killed service is only noticed after 15 minutes
            .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(4).build()).build());

    private UUID submission;
    private int newestRound = 1;
    private int readRound;
    private DraftRef pending;
    private Decision decision;
    private boolean busy;

    @Override
    public String run(UUID submissionId, Settings settings) {
        submission = submissionId;
        try {
            return process(settings);
        } catch (ActivityFailure e) {
            quick.setStatus(submission, Status.FAILED);   // visible in the desk; the cause is in the Temporal history
            throw e;
        }
    }

    private String process(Settings settings) {
        while (true) {
            int openItems = read();
            if (openItems > 0) {
                Next next = askBroker(settings);
                if (next == Next.READ_AGAIN) continue;
            }
            propose(slow.prepareFile(submission), Status.AWAITING_FILE_APPROVAL);
            Workflow.await(() -> decided() || hasNews());
            if (!decided()) { withdraw(); continue; }
            boolean approved = decision.approve();
            if (approved) quick.releaseFile(decision.draftId());
            quick.setStatus(submission, approved ? Status.REFERRED : Status.CLOSED);
            Workflow.await(Workflow::isEveryHandlerFinished);
            return approved ? "REFERRED" : "CLOSED";
        }
    }

    private int read() {
        quick.setStatus(submission, Status.READING);
        while (readRound < newestRound) {
            int round = readRound + 1;
            List<UUID> documents = slow.readDocuments(submission, round);
            List<Promise<Void>> work = documents.stream().map(d -> Async.procedure(slow::extract, d)).toList();
            Promise.allOf(work).get();
            readRound = round;
        }
        return slow.analyze(submission, readRound, true);
    }

    private enum Next { READ_AGAIN, PREPARE_FILE }

    private Next askBroker(Settings settings) {
        for (int reminder = 0; reminder <= settings.maxReminders(); reminder++) {
            propose(slow.draftEmail(submission, reminder > 0), Status.AWAITING_EMAIL_APPROVAL);
            Workflow.await(() -> decided() || hasNews());
            if (!decided()) { withdraw(); return Next.READ_AGAIN; }
            if (!decision.approve()) return hasNews() ? Next.READ_AGAIN : Next.PREPARE_FILE;   // the person does not want to ask
            quick.sendEmail(decision.draftId());
            quick.setStatus(submission, Status.WAITING_FOR_BROKER);
            if (Workflow.await(Duration.ofSeconds(settings.reminderAfterSeconds()), this::hasNews)) return Next.READ_AGAIN;
        }
        return Next.PREPARE_FILE;   // no answer: the file goes to the underwriter with its open items
    }

    private void propose(DraftRef draft, Status status) {
        decision = null;
        pending = draft;
        quick.setStatus(submission, status);
    }

    private void withdraw() {
        pending = null;
        quick.withdrawDraft(submission);
    }

    private boolean decided() { return decision != null && !busy; }

    /** News waits while a person's edit or decision is being stored, so the two cannot cross. */
    private boolean hasNews() { return newestRound > readRound && !busy; }

    @Override
    public void brokerReplied(int round) { newestRound = Math.max(newestRound, round); }

    @Override
    public void validateDecide(Decision d) { check(d.draftId(), d.sha256(), d.actor()); }

    @Override
    public void decide(Decision d) {
        busy = true;
        try {
            quick.recordDecision(d);
            pending = null;
            decision = d;
        } finally {
            busy = false;
        }
    }

    @Override
    public void validateEdit(Edit e) {
        check(e.draftId(), e.sha256(), e.actor());
        if (!pending.email()) throw new IllegalArgumentException("only the broker email can be edited");
    }

    @Override
    public DraftRef edit(Edit e) {
        busy = true;
        try {
            pending = quick.saveEdit(submission, e);
            return pending;
        } finally {
            busy = false;
        }
    }

    private void check(UUID draft, String sha256, String actor) {
        if (pending == null || busy || decision != null) throw new IllegalStateException("there is no draft to decide on");
        if (!pending.id().equals(draft) || !pending.sha256().equals(sha256)) throw new IllegalStateException("the draft changed; read the newest version");
        if (actor == null || actor.isBlank()) throw new IllegalArgumentException("a decision needs a person");
    }
}
