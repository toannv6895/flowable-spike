package com.example.spike.notification.domain;

import java.util.Set;

/**
 * Notification model vocabulary [observed-demo 2026-12-18]:
 * {@code {key,name,description,inputParameters:[{name,label,type,
 * required,description}],entries:[{event,customEventKey,condition,
 * deliveryMethods:[email,teams],recipients:[...],users,groups,title,
 * body,titleSource/bodySource:text|template|default,templateKey,
 * titleTemplateKey,botRegistrationKey}]}}. Empty entries validate as
 * {@code missingNotificationEntries} on the demo. Local extensions
 * [own]: {@code links:[{scopeType,definitionKey}]} binds the model to
 * a BPMN/CMMN definition for lifecycle hooks (demo link tiers
 * element/root/app observed, exact shape not), and an instance
 * variable {@code notificationKey} binds one instance.
 */
public final class NotificationModelConstants {

    public static final String MODEL_KEY_PATTERN =
            "[A-Za-z][A-Za-z0-9_-]*";
    public static final Set<String> EVENTS = Set.of(
            "taskCreated", "taskAssigned", "taskCompleted",
            "taskCancelled", "instanceCreated", "instanceCompleted",
            "instanceCancelled", "businessStatusChanged", "stageStarted",
            "stageCompleted", "milestoneReached", "identityLinkAdded",
            "identityLinkRemoved", "custom");
    public static final Set<String> DELIVERY_METHODS = Set.of(
            "email", "teams");
    public static final Set<String> RECIPIENTS = Set.of(
            "taskAssignee", "taskOwner", "candidateUsers",
            "candidateGroupMembers", "taskParticipants", "taskWatchers",
            "initiator", "involvedUsers", "participants", "watchers",
            "instanceOwner", "instanceAssignee", "users", "groups",
            "linkedUser");
    public static final Set<String> SOURCES = Set.of(
            "text", "template", "default");
    public static final Set<String> PARAMETER_TYPES = Set.of(
            "string", "long", "integer", "double", "boolean", "date");

    public static final String SEED_KEY = "loanTaskNotification";
    public static final String SEED_NAME = "Loan Task Notification";

    public static final String ERR_NOT_FOUND = "NOTIFICATION_MODEL_NOT_FOUND";
    public static final String ERR_INVALID = "NOTIFICATION_MODEL_INVALID";
    public static final String ERR_CONFLICT = "NOTIFICATION_MODEL_CONFLICT";
    public static final String ERR_MISSING_ENTRIES =
            "missingNotificationEntries";
    public static final String ERR_UNSUPPORTED_DELIVERY =
            "NOTIFICATION_DELIVERY_UNSUPPORTED";
    public static final String ERR_PARAMETER =
            "NOTIFICATION_PARAMETER_INVALID";

    private NotificationModelConstants() {
    }
}
