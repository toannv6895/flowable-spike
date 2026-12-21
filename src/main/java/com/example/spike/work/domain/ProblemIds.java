package com.example.spike.work.domain;

/** Validation/problem ids returned by the Work API. */
public final class ProblemIds {
    public static final String TASK_NOT_FOUND = "taskNotFound";
    /** Claim attempted on a task already assigned to someone else (409). */
    public static final String TASK_ALREADY_CLAIMED = "taskAlreadyClaimed";
    /** Claim attempted by a user outside the task's candidates (403). */
    public static final String TASK_NOT_CANDIDATE = "taskNotCandidate";
    /** Complete attempted on an unassigned task (409): claim first. */
    public static final String TASK_NOT_CLAIMED = "taskNotClaimed";
    /** Mutation on a completed (read-only) task (409). */
    public static final String TASK_COMPLETED = "taskCompleted";
    /** Concurrent claim/complete lost the race (409). */
    public static final String TASK_CONFLICT = "taskConflict";
    /** Unknown task inbox filter (400). */
    public static final String TASK_FILTER_INVALID = "taskFilterInvalid";
    /** Claim attempted without a user identity header (403). */
    public static final String MISSING_USER_IDENTITY = "missingUserIdentity";
    /** Document has no downloadable bytes (legacy URL attachment). */
    public static final String DOCUMENT_CONTENT_NOT_AVAILABLE =
            "documentContentNotAvailable";
    public static final String FILE_EMPTY = "fileEmpty";
    public static final String FILE_TOO_LARGE = "fileTooLarge";
    public static final String FILE_TYPE_NOT_ALLOWED = "fileTypeNotAllowed";

    private ProblemIds() {
    }
}
