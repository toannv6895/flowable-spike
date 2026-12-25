package com.example.spike.security.http;

/** Đường REST quản trị RBAC nền (chỉ admin tenant). */
public final class ApiPaths {

    public static final String BASE = "/api/rbac";
    public static final String PERMISSIONS = "/permissions";
    public static final String PERMISSION_ACCESS =
            "/permissions/{key}/access";
    public static final String PERMISSION_CHANGES =
            "/permissions/{key}/changes";
    public static final String PREVIEW = "/preview";
    public static final String MATRIX = "/matrix";
    public static final String MATRIX_CELLS = "/matrix/cells";
    public static final String PREVIEW_CLAIMS = "/preview/claims";
    public static final String CLAIMS_MAPPING = "/claims-mapping";
    public static final String PENDING_SUBJECT_GRANTS =
            "/pending-subject-grants";
    public static final String ROLES = "/roles";
    public static final String ROLE = "/roles/{roleKey}";
    public static final String ROLE_VERSIONS = "/roles/{roleKey}/versions";
    public static final String ROLE_DRAFT = "/roles/{roleKey}/draft";
    public static final String ROLE_PUBLISH = "/roles/{roleKey}/publish";
    public static final String ROLE_RETIRE = "/roles/{roleKey}/retire";
    public static final String ASSIGNMENTS =
            "/roles/{roleKey}/assignments";
    public static final String ASSIGNMENT =
            "/roles/{roleKey}/assignments/{assignmentId}";
    public static final String SIMULATE = "/simulate";
    public static final String ME_PERMISSIONS = "/me/permissions";
    public static final String EFFECTIVE_PERMISSIONS =
            "/effective-permissions";
    public static final String SHADOW_DECISIONS = "/shadow/decisions";
    public static final String SHADOW_COMPARE = "/shadow/compare";
    public static final String SYSTEM_ROLES_SEED =
            "/system-roles/seed";
    public static final String SYSTEM_ROLES_ALLOWED_GROUPS =
            "/system-roles/allowed-groups";
    public static final String SOD_RULES = "/sod-rules";
    public static final String SOD_RULE = "/sod-rules/{ruleKey}";
    public static final String PUBLISH_APPROVALS =
            "/publish-approvals";
    public static final String PUBLISH_APPROVAL_APPROVE =
            "/publish-approvals/{approvalId}/approve";
    public static final String PUBLISH_APPROVAL_REJECT =
            "/publish-approvals/{approvalId}/reject";

    public static final String PERSONAS = "/personas";
    public static final String PERSONA = "/personas/{personaKey}";
    public static final String PERSONA_VERSIONS =
            "/personas/{personaKey}/versions";
    public static final String PERSONA_PREVIEW =
            "/personas/{personaKey}/preview";
    public static final String PERSONA_TEST_AS_USER =
            "/personas/{personaKey}/test-as-user";
    public static final String PERSONA_DIFF = "/personas/diff";

    private ApiPaths() {
    }
}
