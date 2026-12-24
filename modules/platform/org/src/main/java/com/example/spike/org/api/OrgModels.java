package com.example.spike.org.api;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Wire models of the org directory API. Requests accept the documented field
 * names plus a few aliases (managerId, fromUserId, startAt...) so callers do
 * not break on naming variants; unknown fields are ignored. Delegate dates
 * are ISO-8601 strings (instant, offset date-time, local date-time in
 * Asia/Ho_Chi_Minh, or a plain date).
 */
public final class OrgModels {

    private OrgModels() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UnitRequest(String code, String name, Long parentId, String parentCode,
                              @JsonAlias("managerId") String managerUserId, String type,
                              Boolean active, Integer sortOrder, String description,
                              String validFrom, String validTo) {
    }

    public record UnitView(Long id, String tenantId, String code, String name, Long parentId,
                           String parentCode, String managerUserId, String type, boolean active,
                           Integer sortOrder, String description, int childCount, int userCount,
                           String validFrom, String validTo, boolean activeNow) {
    }

    /** Nested tree node: unit plus its users, positions and child units. */
    public record TreeNode(Long id, String code, String name, Long parentId, String parentCode,
                           String managerUserId, String type, boolean active, Integer sortOrder,
                           List<UserView> users, List<PositionView> positions,
                           List<TreeNode> children) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PositionRequest(String code, String name, Long orgUnitId, String orgUnitCode,
                                  Integer level,
                                  @JsonAlias("limit") BigDecimal authorityLimit,
                                  String currency, Boolean active, String description) {
    }

    public record PositionView(Long id, String tenantId, String code, String name, Long orgUnitId,
                               String orgUnitCode, int level, BigDecimal authorityLimit,
                               String currency, boolean active, String description,
                               List<String> holderUserIds) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserRequest(@JsonAlias({"username", "code"}) String userId,
                              @JsonAlias("name") String displayName, String email,
                              Long orgUnitId, String orgUnitCode,
                              @JsonAlias("managerId") String managerUserId,
                              List<String> positionCodes, String positionCode,
                              Boolean active, String positionValidFrom,
                              String positionValidTo,
                              @JsonAlias("employeeNumber") String employeeId) {
        /** Constructor cũ không employeeId cho caller/test cũ. */
        public UserRequest(String userId, String displayName, String email,
                           Long orgUnitId, String orgUnitCode,
                           String managerUserId, List<String> positionCodes,
                           String positionCode, Boolean active,
                           String positionValidFrom, String positionValidTo) {
            this(userId, displayName, email, orgUnitId, orgUnitCode,
                    managerUserId, positionCodes, positionCode, active,
                    positionValidFrom, positionValidTo, null);
        }
    }

    public record UserView(Long id, String tenantId, String userId, String displayName, String name,
                           String email, Long orgUnitId, String orgUnitCode, String managerUserId,
                           List<String> positionCodes, String primaryPositionCode,
                           Integer level, BigDecimal authorityLimit, boolean active,
                           String employeeId) {
        /** Constructor cũ không employeeId cho caller/test cũ. */
        public UserView(Long id, String tenantId, String userId, String displayName,
                        String name, String email, Long orgUnitId, String orgUnitCode,
                        String managerUserId, List<String> positionCodes,
                        String primaryPositionCode, Integer level,
                        BigDecimal authorityLimit, boolean active) {
            this(id, tenantId, userId, displayName, name, email, orgUnitId,
                    orgUnitCode, managerUserId, positionCodes,
                    primaryPositionCode, level, authorityLimit, active, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DelegateRequest(
            @JsonAlias({"fromUserId", "delegatorId"}) String delegatorUserId,
            @JsonAlias({"toUserId", "delegateId"}) String delegateUserId,
            String scope, String reason,
            @JsonAlias({"startAt", "validFrom", "from"}) String startsAt,
            @JsonAlias({"endAt", "validTo", "to"}) String endsAt,
            @JsonAlias("enabled") Boolean active) {
    }

    /** {@code active} is the enabled flag; {@code activeNow} adds the time window. */
    public record DelegateView(Long id, String tenantId, String delegatorUserId,
                               String delegateUserId, String scope, String reason,
                               String startsAt, String endsAt, boolean active, boolean enabled,
                               boolean activeNow) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ApprovalCheckRequest(String approverId, String initiatorId, BigDecimal amount) {
    }

    /**
     * Approval verdict. {@code reasons} explains the verdict either way;
     * {@code requiredLevel} is the lowest position level whose limit covers
     * the amount (null when no position covers it), {@code limit} the
     * approver's effective authority limit including delegation, and
     * {@code managerChain} the initiator's reporting line upward.
     */
    public record ApprovalCheckView(boolean allowed, List<String> reasons, Integer requiredLevel,
                                    BigDecimal limit, List<String> managerChain,
                                    String approverId, String initiatorId, BigDecimal amount,
                                    String suggestedApproverId) {
    }

    /**
     * Routing resolution. {@code fallback} is true when the primary rule
     * could not produce its natural target (degraded chain or no target);
     * {@code audit} is the human-readable trace of how the target was found.
     */
    public record ResolveView(String userId, String rule, boolean fallback, String audit,
                              String requestedUserId, String originalUserId,
                              boolean delegateApplied, String positionCode, BigDecimal amount,
                              BigDecimal limit, Integer level) {
    }
}
