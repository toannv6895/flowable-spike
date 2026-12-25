package com.example.spike.recordstore.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Chính sách duyệt generic gắn trong khai báo
 * ({@link RecordApprovalBinding#policy()}): snapshot bất biến,
 * quorum, SoD maker-checker, uỷ quyền, hết hạn/escalation.
 * Mọi trường null = mặc định tương thích ngược (một người duyệt,
 * snapshot theo detailFields, maker-checker bật, không hết hạn cứng).
 * Core business-blind: chính sách chỉ nói cơ chế, không biết miền.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RecordApprovalPolicy(
        String quorumMode,
        Integer quorumCount,
        List<String> snapshotFields,
        List<String> conflictUserFields,
        String requestChangesTransition,
        List<String> changesRequestedStatuses,
        Integer expireHours,
        String onExpire,
        String expireTransition,
        List<String> escalationGroups,
        Boolean makerChecker,
        Boolean allowDelegation,
        Boolean requireNoteOnReject) {

    public static final String QUORUM_ANY = "ANY";
    public static final String QUORUM_ALL = "ALL";
    public static final String QUORUM_N_OF_M = "N_OF_M";
    public static final String ON_EXPIRE_ESCALATE_ONLY = "ESCALATE_ONLY";
    public static final String ON_EXPIRE_EXPIRE = "EXPIRE";

    public RecordApprovalPolicy {
        quorumMode = quorumMode == null || quorumMode.isBlank()
                ? QUORUM_ANY : quorumMode.trim().toUpperCase();
        snapshotFields = snapshotFields == null ? List.of()
                : List.copyOf(snapshotFields);
        conflictUserFields = conflictUserFields == null ? List.of()
                : List.copyOf(conflictUserFields);
        changesRequestedStatuses = changesRequestedStatuses == null
                || changesRequestedStatuses.isEmpty()
                ? List.of("CHANGES_REQUESTED")
                : List.copyOf(changesRequestedStatuses);
        onExpire = onExpire == null || onExpire.isBlank()
                ? ON_EXPIRE_ESCALATE_ONLY
                : onExpire.trim().toUpperCase();
        escalationGroups = escalationGroups == null ? List.of()
                : List.copyOf(escalationGroups);
        makerChecker = makerChecker == null || makerChecker;
        allowDelegation = allowDelegation == null || allowDelegation;
        requireNoteOnReject = requireNoteOnReject != null
                && requireNoteOnReject;
    }

    public static RecordApprovalPolicy defaults() {
        return new RecordApprovalPolicy(null, null, null, null, null,
                null, null, null, null, null, null, null, null);
    }

    /** Số phiếu duyệt cần thiết trên {@code seats} người duyệt đóng băng. */
    public int requiredApprovals(int seats) {
        if (seats <= 0) {
            return 1;
        }
        return switch (quorumMode) {
            case QUORUM_ALL -> seats;
            case QUORUM_N_OF_M -> Math.min(seats,
                    Math.max(1, quorumCount == null ? 1 : quorumCount));
            default -> 1;
        };
    }

    public boolean quorumNeedsSeats() {
        return !QUORUM_ANY.equals(quorumMode);
    }
}
