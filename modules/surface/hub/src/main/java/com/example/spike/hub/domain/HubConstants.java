package com.example.spike.hub.domain;

import java.util.Set;

/**
 * Hub phase 1 vocabulary. Provenance: Hub areas/actions follow the
 * Flowable Enterprise Hub documentation 2026.1 [docs]; the local
 * permission names reuse the existing {@code access-hub}/{@code admin}
 * groups [own-decision, see docs/hub-status.md]. Demo Hub was 404, so
 * nothing here is labelled observed-demo.
 */
public final class HubConstants {

    public static final String DEFAULT_TENANT = "default";
    public static final String PERMISSION_HUB = "access-hub";
    public static final String PERMISSION_ADMIN = "admin";
    public static final Set<String> PERMISSIONS =
            Set.of(PERMISSION_HUB, PERMISSION_ADMIN);

    public static final String TYPE_CASE = "case";
    public static final String TYPE_PROCESS = "process";
    public static final String TYPE_TASK = "task";
    public static final Set<String> INSTANCE_TYPES =
            Set.of(TYPE_CASE, TYPE_PROCESS, TYPE_TASK);

    public static final String ENGINE_BPMN = "bpmn";
    public static final String ENGINE_CMMN = "cmmn";
    public static final Set<String> ENGINES =
            Set.of(ENGINE_BPMN, ENGINE_CMMN);

    public static final String JOB_EXECUTABLE = "executable";
    public static final String JOB_TIMER = "timer";
    public static final String JOB_SUSPENDED = "suspended";
    public static final String JOB_DEADLETTER = "deadletter";
    public static final String JOB_HISTORY = "history";
    public static final Set<String> JOB_KINDS = Set.of(JOB_EXECUTABLE,
            JOB_TIMER, JOB_SUSPENDED, JOB_DEADLETTER, JOB_HISTORY);

    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_SUSPENDED = "suspended";
    public static final String STATUS_COMPLETED = "completed";
    public static final String STATUS_TERMINATED = "terminated";
    public static final String STATUS_ASSIGNED = "assigned";
    public static final String STATUS_UNASSIGNED = "unassigned";
    /** Status filter vocabulary for the instance list; anything
     * else is a 400, never a silently empty list (wave1 adv-6). */
    public static final Set<String> INSTANCE_STATUSES = Set.of(
            STATUS_RUNNING, STATUS_SUSPENDED, STATUS_COMPLETED,
            STATUS_TERMINATED, STATUS_ASSIGNED, STATUS_UNASSIGNED);

    public static final String ACTION_SUSPEND = "suspend";
    public static final String ACTION_ACTIVATE = "activate";
    public static final String ACTION_TERMINATE = "terminate";
    public static final String ACTION_DELETE = "delete";
    public static final String ACTION_EXECUTE = "execute";
    public static final String ACTION_RETRY = "retry";
    public static final String ACTION_MOVE = "move";
    public static final String ACTION_RESCHEDULE = "reschedule";
    public static final String ACTION_RETRIES = "retries";
    public static final String ACTION_REBUILD = "rebuild";
    public static final String ACTION_ASSIGN = "assign";
    public static final String ACTION_UNASSIGN = "unassign";
    public static final String ACTION_DELEGATE = "delegate";
    /** Known instance verbs; anything else is rejected before any
     * audit row is written, so caller-invented tokens (e.g. a fake
     * "completed") never enter the audit taxonomy. Suspend/activate
     * stay known verbs: case/task reject them with a specific
     * message in the service. Assign/unassign/delegate are task-only
     * operator verbs (scout-hub P0-2): case/process reject them with
     * a specific message, never a fake success. */
    public static final Set<String> INSTANCE_ACTIONS = Set.of(
            ACTION_SUSPEND, ACTION_ACTIVATE, ACTION_TERMINATE,
            ACTION_DELETE, ACTION_ASSIGN, ACTION_UNASSIGN,
            ACTION_DELEGATE);
    /** Task-only instance verbs. */
    public static final Set<String> TASK_ONLY_ACTIONS = Set.of(
            ACTION_ASSIGN, ACTION_UNASSIGN, ACTION_DELEGATE);
    /** Bulk instance verbs: assign/delegate need a per-task target,
     * so they are not bulk verbs. */
    public static final Set<String> BULK_INSTANCE_ACTIONS = Set.of(
            ACTION_SUSPEND, ACTION_ACTIVATE, ACTION_TERMINATE,
            ACTION_DELETE);
    /** Known job verbs; anything else is a 400 before any audit row
     * is written, so a caller-invented verb never becomes a
     * {@code job.<verb>} audit action (scout-hub P0-4b, same rule as
     * instance verbs). */
    public static final Set<String> JOB_ACTIONS = Set.of(
            ACTION_EXECUTE, ACTION_RETRY, ACTION_MOVE,
            ACTION_RESCHEDULE, ACTION_RETRIES, ACTION_DELETE);

    /** Audit resource types (category HUB). */
    public static final String RES_INSTANCE = "hubInstance";
    public static final String RES_JOB = "hubJob";
    public static final String RES_DEPLOYMENT = "hubDeployment";
    public static final String RES_DEFINITION = "hubDefinition";
    public static final String RES_CONTENT = "hubContentItem";
    public static final String RES_INDEX = "hubIndex";
    public static final String RES_TENANT_VARIABLE =
            "hubTenantVariable";

    /** Unified read panels [docs]; unknown panel = 404. */
    public static final String PANEL_DECISIONS = "decisions";
    public static final String PANEL_MASTER_DATA = "master-data";
    public static final String PANEL_FORM_INSTANCES =
            "form-instances";
    public static final String PANEL_ACTION_INSTANCES =
            "action-instances";
    public static final String PANEL_SEQUENCE_VALUES =
            "sequence-values";
    public static final String PANEL_SLA_AUDIT = "sla-audit";
    public static final String PANEL_VARIABLE_EXTRACTORS =
            "variable-extractors";
    public static final Set<String> PANELS = Set.of(PANEL_DECISIONS,
            PANEL_MASTER_DATA, PANEL_FORM_INSTANCES,
            PANEL_ACTION_INSTANCES, PANEL_SEQUENCE_VALUES,
            PANEL_SLA_AUDIT, PANEL_VARIABLE_EXTRACTORS);
    /** New parity lists cap perPage at 100 [own-decision]. */
    public static final int MAX_PANEL_PAGE_SIZE = 100;
    public static final int MAX_TENANT_VARIABLE_VALUE_BYTES = 8192;
    public static final String REDACTED = "[redacted]";

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 200;
    /**
     * Deepest merged-list window: {@code (page + 1) * perPage} must
     * not exceed this, so a k-source merge fetches at most this many
     * rows per source (hub-inspect-2 design §2.2 [own-decision]).
     * Beyond it the caller gets a 400 "page too deep" instead of a
     * silently wrong page; cursor paging is future work.
     */
    public static final int MAX_MERGE_WINDOW = 10000;
    /**
     * Cap for detail sub-lists only (plan items, activities,
     * related tasks). List/count endpoints no longer scan-cap:
     * filters and counts go to the engine. Detail responses carry
     * {@code activitiesTruncated}/{@code tasksTruncated} when this
     * cap is hit (carry-over, design §3.3).
     */
    public static final int DETAIL_CAP = 2000;
    /** @deprecated alias kept for detail sub-lists; see DETAIL_CAP. */
    @Deprecated
    public static final int MERGE_CAP = DETAIL_CAP;
    public static final int DEFAULT_JOB_RETRIES = 3;
    public static final int MAX_VARIABLES = 200;
    public static final int MAX_VARIABLE_TEXT = 2000;
    public static final int MAX_VARIABLE_NAME = 255;
    /** Object/list variable rendering + write caps (design §3.5). */
    public static final int MAX_VARIABLE_DEPTH = 5;
    public static final int MAX_VARIABLE_NODES = 500;
    public static final int MAX_VARIABLE_NODES_FULL = 5000;
    public static final int MAX_VARIABLE_SERIALIZED = 64 * 1024;
    public static final String MASKED_VALUE = "••••••••";
    public static final String PERMISSION_HUB_READONLY =
            "access-hub-readonly";

    public static final String ERR_FORBIDDEN = "HUB_FORBIDDEN";
    public static final String ERR_NOT_FOUND = "HUB_NOT_FOUND";
    public static final String ERR_INVALID = "HUB_INVALID";
    public static final String ERR_CONFLICT = "HUB_CONFLICT";
    /** Variable changed since the caller read it (409, reload). */
    public static final String ERR_VARIABLE_CONFLICT =
            "HUB_VARIABLE_CONFLICT";
    public static final String ERR_INSTANCE_SUSPENDED =
            "HUB_INSTANCE_SUSPENDED";
    public static final String ERR_VARIABLE_TRUNCATED =
            "HUB_VARIABLE_TRUNCATED";
    /** expectedVersion token for "variable did not exist when read". */
    public static final String VARIABLE_ABSENT_VERSION = "absent";

    private HubConstants() {
    }
}
