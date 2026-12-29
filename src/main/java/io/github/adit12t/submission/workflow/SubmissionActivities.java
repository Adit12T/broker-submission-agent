package io.github.adit12t.submission.workflow;

import io.github.adit12t.submission.domain.Model.Status;
import io.temporal.activity.ActivityInterface;

import java.util.List;
import java.util.UUID;

@ActivityInterface
public interface SubmissionActivities {
    List<UUID> readDocuments(UUID submission, int round);
    void extract(UUID document);
    /** Returns the number of open items that only the broker can answer. */
    int analyze(UUID submission, int version, boolean investigate);
    SubmissionWorkflow.DraftRef draftEmail(UUID submission, boolean reminder);
    SubmissionWorkflow.DraftRef prepareFile(UUID submission);
    SubmissionWorkflow.DraftRef saveEdit(UUID submission, SubmissionWorkflow.Edit edit);
    void recordDecision(SubmissionWorkflow.Decision decision);
    void sendEmail(UUID draft);
    void releaseFile(UUID draft);
    void withdrawDraft(UUID submission);
    void setStatus(UUID submission, Status status);
}
