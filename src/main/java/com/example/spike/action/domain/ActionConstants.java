package com.example.spike.action.domain;

import java.util.Set;

/**
 * Action model vocabulary [observed-demo 2026-12-18]: an action is a
 * reusable menu/button definition whose runtime behaviour is chosen
 * by {@code botKey}; {@code signalName/form/config} are bot
 * parameters and scope/channel/mapped/permission fields decide
 * availability. Only the schema mirrors the demo; seeds and labels
 * are clean-room.
 */
public final class ActionConstants {

    public static final String DEFAULT_TENANT = "default";
    public static final String MODEL_KEY_PATTERN =
            "[A-Za-z][A-Za-z0-9_-]*";
    public static final String BOT_KEY_PATTERN = "[A-Za-z0-9][A-Za-z0-9_-]*";

    // Bot keys (observed).
    public static final String BOT_START_CASE =
            "cmmn-start-case-instance-bot";
    public static final String BOT_CANCEL_CASE = "cmmn-cancel-case-bot";
    public static final String BOT_INJECT_SUBPROCESS =
            "bpmn-inject-dynamic-subprocess-bot";
    /** Bots with a real handler in this codebase. */
    public static final Set<String> SUPPORTED_BOTS =
            Set.of(BOT_START_CASE, BOT_CANCEL_CASE);

    public static final String SCOPE_CMMN = "cmmn";
    public static final String SCOPE_BPMN = "bpmn";
    public static final String SCOPE_TASK = "task";
    public static final Set<String> SCOPES =
            Set.of(SCOPE_CMMN, SCOPE_BPMN, SCOPE_TASK);

    public static final String CHANNEL_MENU = "menu";
    public static final String CHANNEL_QUICK_MENU = "quick-menu";
    public static final Set<String> CHANNELS =
            Set.of(CHANNEL_MENU, CHANNEL_QUICK_MENU);

    // Seeds (clean-room equivalents of the observed start/cancel pair).
    public static final String SEED_CREATE_KEY = "createLoanCaseAction";
    public static final String SEED_CREATE_NAME = "Create Loan Case";
    public static final String SEED_CREATE_CASE_KEY = "loanCase";
    public static final String SEED_CREATE_FORM_KEY = "loanApplication";
    public static final String SEED_CANCEL_KEY = "cancelCaseAction";
    public static final String SEED_CANCEL_NAME = "Cancel Case";

    // Error codes.
    public static final String ERR_NOT_FOUND = "ACTION_NOT_FOUND";
    public static final String ERR_INVALID = "ACTION_INVALID";
    public static final String ERR_CONFLICT = "ACTION_CONFLICT";
    public static final String ERR_FORBIDDEN = "ACTION_FORBIDDEN";
    public static final String ERR_BOT_UNSUPPORTED =
            "ACTION_BOT_UNSUPPORTED";
    public static final String ERR_NOT_APPLICABLE =
            "ACTION_NOT_APPLICABLE";

    private ActionConstants() {
    }
}
