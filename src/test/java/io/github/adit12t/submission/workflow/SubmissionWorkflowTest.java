package io.github.adit12t.submission.workflow;

import io.github.adit12t.submission.domain.Model.Status;
import io.github.adit12t.submission.workflow.SubmissionWorkflow.*;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.testing.TestWorkflowEnvironment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs the real workflow code on Temporal's test server, where three days pass in a moment. */
class SubmissionWorkflowTest {
    private final TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance();
    private final Fake fake = new Fake();
    private SubmissionWorkflow flow;

    static class Fake implements SubmissionActivities {
        final List<String> log = new CopyOnWriteArrayList<>();
        volatile int openItems = 1;
        volatile DraftRef pending;

        private DraftRef next(String kind, boolean email) { log.add(kind); return pending = new DraftRef(UUID.randomUUID(), UUID.randomUUID().toString(), email); }
        @Override public List<UUID> readDocuments(UUID s, int round) { log.add("read " + round); return List.of(UUID.randomUUID(), UUID.randomUUID()); }
        @Override public void extract(UUID d) { }
        @Override public int analyze(UUID s, int v, boolean i) { return openItems; }
        @Override public DraftRef draftEmail(UUID s, boolean reminder) { return next(reminder ? "reminder" : "email", true); }
        @Override public DraftRef prepareFile(UUID s) { return next("file", false); }
        @Override public DraftRef saveEdit(UUID s, Edit e) { return next("edited", true); }
        @Override public void recordDecision(Decision d) { log.add(d.approve() ? "approved" : "rejected"); }
        @Override public void sendEmail(UUID d) { log.add("sent"); }
        @Override public void releaseFile(UUID d) { log.add("released"); }
        @Override public void withdrawDraft(UUID s) { log.add("withdrawn"); }
        @Override public void setStatus(UUID s, Status st) { log.add(st.name()); }
    }

    @BeforeEach
    void start() {
        var worker = env.newWorker(SubmissionWorkflow.QUEUE);
        worker.registerWorkflowImplementationTypes(SubmissionWorkflowImpl.class);
        worker.registerActivitiesImplementations(fake);
        env.start();
        flow = env.getWorkflowClient().newWorkflowStub(SubmissionWorkflow.class, WorkflowOptions.newBuilder().setTaskQueue(SubmissionWorkflow.QUEUE).build());
    }

    @AfterEach
    void stop() { env.close(); }

    private void run() { WorkflowClient.start(flow::run, UUID.randomUUID(), new Settings(Duration.ofDays(3).toSeconds(), 2)); }

    private void until(BooleanSupplier done) {
        for (int i = 0; i < 400; i++) {
            if (done.getAsBoolean()) return;
            env.sleep(Duration.ofMillis(20));
            try { Thread.sleep(5); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        }
        throw new AssertionError("did not happen: " + fake.log);
    }

    private long count(String what) { return fake.log.stream().filter(what::equals).count(); }

    private Decision decision(boolean approve) { return new Decision(fake.pending.id(), fake.pending.sha256(), approve, "asha", "reason"); }

    private String result() { return WorkflowStub.fromTyped(flow).getResult(String.class); }

    @Test
    void nothingLeavesWithoutADecision() {
        run();
        until(() -> count("AWAITING_EMAIL_APPROVAL") == 1);
        env.sleep(Duration.ofDays(60));
        assertThat(fake.log).doesNotContain("sent", "released", "approved");
    }

    @Test
    void aReplyIsReadAndThenTheFileIsReleased() {
        run();
        until(() -> count("AWAITING_EMAIL_APPROVAL") == 1);
        flow.decide(decision(true));
        until(() -> count("WAITING_FOR_BROKER") == 1);
        fake.openItems = 0;
        flow.brokerReplied(2);
        until(() -> count("AWAITING_FILE_APPROVAL") == 1);
        flow.decide(decision(true));
        assertThat(result()).isEqualTo("REFERRED");
        assertThat(count("sent")).isEqualTo(1);
        assertThat(count("released")).isEqualTo(1);
        assertThat(count("read 2")).isEqualTo(1);
    }

    @Test
    void anOldOrChangedDraftCannotBeApproved() {
        run();
        until(() -> count("AWAITING_EMAIL_APPROVAL") == 1);
        DraftRef old = fake.pending;
        assertThatThrownBy(() -> flow.decide(new Decision(old.id(), "other text", true, "asha", null))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> flow.decide(new Decision(old.id(), old.sha256(), true, " ", null))).isInstanceOf(RuntimeException.class);
        flow.edit(new Edit(old.id(), old.sha256(), "s", "b", "asha"));
        assertThatThrownBy(() -> flow.decide(new Decision(old.id(), old.sha256(), true, "asha", null))).isInstanceOf(RuntimeException.class);
        assertThat(fake.log).doesNotContain("approved", "sent");
        flow.decide(decision(true));
        until(() -> count("sent") == 1);
    }

    @Test
    void remindersAlsoNeedApprovalAndThenThePersonGetsTheFile() {
        run();
        for (int i = 1; i <= 3; i++) {
            int n = i;
            until(() -> count("AWAITING_EMAIL_APPROVAL") == n);
            flow.decide(decision(true));
            until(() -> count("sent") == n);
            env.sleep(Duration.ofDays(4));
        }
        until(() -> count("AWAITING_FILE_APPROVAL") == 1);
        assertThat(count("reminder")).isEqualTo(2);
        assertThat(count("sent")).isEqualTo(3);
    }

    @Test
    void newInformationWithdrawsTheDraftThatWaits() {
        run();
        until(() -> count("AWAITING_EMAIL_APPROVAL") == 1);
        DraftRef old = fake.pending;
        flow.brokerReplied(2);
        until(() -> count("AWAITING_EMAIL_APPROVAL") == 2);
        assertThat(count("withdrawn")).isEqualTo(1);
        assertThatThrownBy(() -> flow.decide(new Decision(old.id(), old.sha256(), true, "asha", null))).isInstanceOf(RuntimeException.class);
    }

    @Test
    void aRejectedFileClosesTheSubmission() {
        fake.openItems = 0;
        run();
        until(() -> count("AWAITING_FILE_APPROVAL") == 1);
        flow.decide(decision(false));
        assertThat(result()).isEqualTo("CLOSED");
        assertThat(fake.log).doesNotContain("released");
    }
}
