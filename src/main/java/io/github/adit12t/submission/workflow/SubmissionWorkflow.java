package io.github.adit12t.submission.workflow;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.UpdateValidatorMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

import java.util.UUID;

/** The life of one submission. It can last for weeks. Only ids and hashes are in the history, never broker data. */
@WorkflowInterface
public interface SubmissionWorkflow {
    String QUEUE = "submissions";

    static String id(UUID submission) { return "submission-" + submission; }

    record Settings(long reminderAfterSeconds, int maxReminders) {}
    record Decision(UUID draftId, String sha256, boolean approve, String actor, String reason) {}
    record Edit(UUID draftId, String sha256, String subject, String body, String actor) {}
    record DraftRef(UUID id, String sha256, boolean email) {}

    @WorkflowMethod
    String run(UUID submissionId, Settings settings);

    @SignalMethod
    void brokerReplied(int round);

    /** Answers when the decision is stored. */
    @UpdateMethod
    void decide(Decision decision);

    @UpdateValidatorMethod(updateName = "decide")
    void validateDecide(Decision decision);

    /** Replaces the pending draft with changed text. The new text needs its own approval. */
    @UpdateMethod
    DraftRef edit(Edit edit);

    @UpdateValidatorMethod(updateName = "edit")
    void validateEdit(Edit edit);
}
