package com.example.spike.notification.application;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.content.application.DocumentRenderService;
import com.example.spike.content.application.TemplateService;
import com.example.spike.content.domain.TemplateConstants;
import com.example.spike.identity.sync.CanonicalGroup;
import com.example.spike.identity.sync.GroupMemberRepository;
import com.example.spike.modeling.application.SafeExpressionEvaluator;
import com.example.spike.notification.application.NotificationDefinitionService.NotificationModel;
import com.example.spike.notification.domain.NotificationException;
import com.example.spike.notification.domain.NotificationModelConstants;
import com.example.spike.org.application.OrgRoutingService;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * Executes a notification model: entry matching (event/custom key),
 * safe condition, recipient resolution, title/body rendering
 * (text/template/default) and email delivery through the shared
 * queue. Teams delivery is a clear 422, never faked. Preview renders
 * without queueing; test-send queues (QUEUED while SMTP is off).
 * Required inputParameters missing -> the entry is skipped with a
 * stated reason in preview/trigger results, and test-send fails 400.
 */
@Service
public class NotificationRuntimeService {

    /** Runtime facts an entry resolves recipients/variables against. */
    public record Context(String tenant, String event,
                          String customEventKey,
                          Map<String, Object> variables,
                          String taskAssignee, String taskOwner,
                          List<String> candidateUsers,
                          List<String> candidateGroups,
                          List<String> participants,
                          List<String> watchers, String initiator,
                          String instanceOwner, String instanceAssignee,
                          String linkedUser, String caseInstanceId,
                          String processInstanceId, String taskId) {
        public Context {
            variables = variables == null ? Map.of() : variables;
            candidateUsers = orEmpty(candidateUsers);
            candidateGroups = orEmpty(candidateGroups);
            participants = orEmpty(participants);
            watchers = orEmpty(watchers);
        }

        private static List<String> orEmpty(List<String> values) {
            return values == null ? List.of() : values;
        }

        public static Builder builder(String tenant, String event) {
            return new Builder(tenant, event);
        }

        public static final class Builder {
            private final String tenant;
            private final String event;
            private String customEventKey;
            private Map<String, Object> variables = Map.of();
            private String taskAssignee;
            private String taskOwner;
            private List<String> candidateUsers;
            private List<String> candidateGroups;
            private List<String> participants;
            private List<String> watchers;
            private String initiator;
            private String instanceOwner;
            private String instanceAssignee;
            private String linkedUser;
            private String caseInstanceId;
            private String processInstanceId;
            private String taskId;

            private Builder(String tenant, String event) {
                this.tenant = tenant;
                this.event = event;
            }

            public Builder customEventKey(String v) {
                customEventKey = v; return this;
            }
            public Builder variables(Map<String, Object> v) {
                variables = v; return this;
            }
            public Builder taskAssignee(String v) {
                taskAssignee = v; return this;
            }
            public Builder taskOwner(String v) {
                taskOwner = v; return this;
            }
            public Builder candidateUsers(List<String> v) {
                candidateUsers = v; return this;
            }
            public Builder candidateGroups(List<String> v) {
                candidateGroups = v; return this;
            }
            public Builder participants(List<String> v) {
                participants = v; return this;
            }
            public Builder watchers(List<String> v) {
                watchers = v; return this;
            }
            public Builder initiator(String v) {
                initiator = v; return this;
            }
            public Builder instanceOwner(String v) {
                instanceOwner = v; return this;
            }
            public Builder instanceAssignee(String v) {
                instanceAssignee = v; return this;
            }
            public Builder linkedUser(String v) {
                linkedUser = v; return this;
            }
            public Builder caseInstanceId(String v) {
                caseInstanceId = v; return this;
            }
            public Builder processInstanceId(String v) {
                processInstanceId = v; return this;
            }
            public Builder taskId(String v) {
                taskId = v; return this;
            }

            public Context build() {
                return new Context(tenant, event, customEventKey,
                        variables, taskAssignee, taskOwner,
                        candidateUsers, candidateGroups, participants,
                        watchers, initiator, instanceOwner,
                        instanceAssignee, linkedUser, caseInstanceId,
                        processInstanceId, taskId);
            }
        }
    }

    /** One rendered entry (preview) or queued mail (send). */
    public record Outcome(String event, String customEventKey,
                          List<String> recipients, String title,
                          String body, String status, Long queueId,
                          String reason) {
    }

    private final NotificationDefinitionService definitions;
    private final NotificationService queue;
    private final NotificationTemplateRenderer renderer;
    private final SafeExpressionEvaluator expressions;
    private final OrgRoutingService orgRouting;
    private final GroupMemberRepository groupMembers;
    private final TemplateService templates;
    private final DocumentRenderService documentRenderer;

    public NotificationRuntimeService(
            NotificationDefinitionService definitions,
            NotificationService queue,
            NotificationTemplateRenderer renderer,
            SafeExpressionEvaluator expressions,
            OrgRoutingService orgRouting,
            GroupMemberRepository groupMembers,
            TemplateService templates,
            DocumentRenderService documentRenderer) {
        this.definitions = definitions;
        this.queue = queue;
        this.renderer = renderer;
        this.expressions = expressions;
        this.orgRouting = orgRouting;
        this.groupMembers = groupMembers;
        this.templates = templates;
        this.documentRenderer = documentRenderer;
    }

    /** Renders matching entries; never writes the queue. */
    public List<Outcome> preview(String tenant, String key, Context ctx) {
        return run(tenant, key, ctx, false, false);
    }

    /** Queues matching entries; required-parameter gaps fail 400. */
    public List<Outcome> testSend(String tenant, String key, Context ctx) {
        return run(tenant, key, ctx, true, true);
    }

    /**
     * Lifecycle/custom trigger: queues matching entries, skipping
     * (with reason) entries whose required parameters are missing or
     * whose condition is false/unsupported. Teams entries surface as
     * skipped-unsupported here instead of failing the engine event.
     */
    public List<Outcome> trigger(String tenant, String key, Context ctx) {
        return run(tenant, key, ctx, true, false);
    }

    private List<Outcome> run(String tenant, String key, Context ctx,
                              boolean send, boolean strict) {
        NotificationModel model = definitions.getModel(tenant, key);
        List<String> missing = missingRequired(model.content(),
                ctx.variables());
        List<Outcome> outcomes = new ArrayList<>();
        for (JsonNode entry : entries(model.content())) {
            String event = NotificationDefinitionService.text(entry,
                    "event");
            String customKey = NotificationDefinitionService.text(entry,
                    "customEventKey");
            if (!matches(ctx, event, customKey)) {
                continue;
            }
            if (!missing.isEmpty()) {
                if (strict) {
                    throw new NotificationException(
                            NotificationModelConstants.ERR_PARAMETER, 400,
                            "Required input parameter(s) missing: "
                                    + missing);
                }
                outcomes.add(new Outcome(event, customKey, List.of(),
                        null, null, "SKIPPED", null,
                        "required input parameter(s) missing: "
                                + missing));
                continue;
            }
            String condition = NotificationDefinitionService.text(entry,
                    "condition");
            if (condition != null) {
                Boolean result = expressions.evaluateCondition(condition,
                        ctx.variables());
                if (result == null) {
                    if (strict) {
                        throw NotificationDefinitionService.invalid(
                                "Unsupported condition: " + condition);
                    }
                    outcomes.add(new Outcome(event, customKey, List.of(),
                            null, null, "SKIPPED", null,
                            "unsupported condition"));
                    continue;
                }
                if (!result) {
                    outcomes.add(new Outcome(event, customKey, List.of(),
                            null, null, "SKIPPED", null,
                            "condition false"));
                    continue;
                }
            }
            List<String> delivery = strings(entry.get("deliveryMethods"));
            if (delivery.isEmpty()) {
                delivery = List.of("email");
            }
            if (delivery.contains("teams")
                    && !delivery.contains("email")) {
                if (strict || send && ctx.customEventKey() != null) {
                    throw unsupportedTeams(key);
                }
                outcomes.add(new Outcome(event, customKey, List.of(),
                        null, null, "SKIPPED", null,
                        "teams delivery unsupported"));
                continue;
            }
            List<String> recipients = resolveRecipients(tenant, entry,
                    ctx);
            String title = renderPart(tenant, model, entry, "title",
                    "titleSource", "titleTemplateKey", ctx);
            String body = renderPart(tenant, model, entry, "body",
                    "bodySource", "templateKey", ctx);
            if (!send) {
                outcomes.add(new Outcome(event, customKey, recipients,
                        title, body, "PREVIEW", null,
                        delivery.contains("teams")
                                ? "teams delivery unsupported, "
                                        + "email preview only"
                                : null));
                continue;
            }
            var queued = queue.enqueueRendered(tenant, recipients,
                    List.of(), title, body, "text",
                    NotificationService.SOURCE_NOTIFICATION_MODEL,
                    ctx.caseInstanceId(), ctx.processInstanceId(),
                    key, model.version(), ctx.taskId());
            outcomes.add(new Outcome(event, customKey, recipients,
                    title, body, queued.entity().getStatus(),
                    queued.entity().getId(),
                    delivery.contains("teams")
                            ? "teams delivery unsupported, "
                                    + "email queued only"
                            : queued.result().detail()));
        }
        return outcomes;
    }

    private NotificationException unsupportedTeams(String key) {
        return new NotificationException(
                NotificationModelConstants.ERR_UNSUPPORTED_DELIVERY, 422,
                "Teams delivery is not supported (notification "
                        + key + "); use email");
    }

    private boolean matches(Context ctx, String event, String customKey) {
        if (ctx.event() == null) {
            return true;
        }
        if (!ctx.event().equals(event)) {
            return false;
        }
        return !"custom".equals(event)
                || ctx.customEventKey() == null
                || ctx.customEventKey().equals(customKey);
    }

    private List<JsonNode> entries(JsonNode content) {
        List<JsonNode> entries = new ArrayList<>();
        JsonNode node = content == null ? null : content.get("entries");
        if (node != null && node.isArray()) {
            node.forEach(entries::add);
        }
        return entries;
    }

    private List<String> missingRequired(JsonNode content,
                                         Map<String, Object> variables) {
        List<String> missing = new ArrayList<>();
        JsonNode parameters = content.get("inputParameters");
        if (parameters != null && parameters.isArray()) {
            for (JsonNode parameter : parameters) {
                if (!parameter.path("required").asBoolean(false)) {
                    continue;
                }
                String name = NotificationDefinitionService.text(
                        parameter, "name");
                Object value = name == null ? null : variables.get(name);
                if (value == null
                        || (value instanceof String text
                        && text.isBlank())) {
                    missing.add(name);
                }
            }
        }
        return missing;
    }

    private List<String> resolveRecipients(String tenant, JsonNode entry,
                                           Context ctx) {
        Set<String> userIds = new LinkedHashSet<>();
        List<String> direct = new ArrayList<>();
        for (String recipient : strings(entry.get("recipients"))) {
            switch (recipient) {
                case "taskAssignee" -> add(userIds, ctx.taskAssignee());
                case "taskOwner" -> add(userIds, ctx.taskOwner());
                case "candidateUsers" ->
                        ctx.candidateUsers().forEach(u -> add(userIds, u));
                case "candidateGroupMembers" -> ctx.candidateGroups()
                        .forEach(g -> groupUserIds(tenant, g)
                                .forEach(u -> add(userIds, u)));
                case "taskParticipants", "participants" ->
                        ctx.participants().forEach(u -> add(userIds, u));
                case "taskWatchers", "watchers" ->
                        ctx.watchers().forEach(u -> add(userIds, u));
                case "initiator" -> add(userIds, ctx.initiator());
                case "involvedUsers" -> {
                    add(userIds, ctx.initiator());
                    add(userIds, ctx.taskAssignee());
                    ctx.participants().forEach(u -> add(userIds, u));
                }
                case "instanceOwner" -> add(userIds, ctx.instanceOwner());
                case "instanceAssignee" ->
                        add(userIds, ctx.instanceAssignee());
                case "linkedUser" -> add(userIds, ctx.linkedUser());
                case "users" -> strings(entry.get("users"))
                        .forEach(u -> add(userIds, u));
                case "groups" -> strings(entry.get("groups"))
                        .forEach(g -> groupUserIds(tenant, g)
                                .forEach(u -> add(userIds, u)));
                default -> {
                    // validated at deploy
                }
            }
        }
        // users/groups without an explicit recipients entry still count
        // when recipients is absent (editor convenience).
        if (strings(entry.get("recipients")).isEmpty()) {
            strings(entry.get("users")).forEach(u -> add(userIds, u));
            strings(entry.get("groups")).forEach(g ->
                    groupUserIds(tenant, g).forEach(u -> add(userIds, u)));
        }
        for (String userId : userIds) {
            if (userId.contains("@")) {
                direct.add(userId);
            } else {
                String email = orgRouting.emailOf(tenant, userId);
                direct.add(email == null || email.isBlank()
                        ? userId : email);
            }
        }
        return List.copyOf(new LinkedHashSet<>(direct));
    }

    private List<String> groupUserIds(String tenant, String group) {
        List<String> users = new ArrayList<>();
        for (String kind : List.of(CanonicalGroup.KIND_GROUP,
                CanonicalGroup.KIND_ROLE)) {
            groupMembers.findByTenantIdAndKindAndGroupKey(tenant, kind,
                    group).forEach(member -> users.add(member.getUserId()));
        }
        return users;
    }

    private String renderPart(String tenant, NotificationModel model,
                              JsonNode entry, String field,
                              String sourceField, String templateField,
                              Context ctx) {
        String source = NotificationDefinitionService.text(entry,
                sourceField);
        if (source == null) {
            source = "text";
        }
        Map<String, Object> variables = new LinkedHashMap<>(
                ctx.variables());
        variables.putIfAbsent("notificationKey", model.key());
        variables.putIfAbsent("event", ctx.event());
        variables.putIfAbsent("taskId", ctx.taskId());
        variables.putIfAbsent("caseInstanceId", ctx.caseInstanceId());
        variables.putIfAbsent("processInstanceId",
                ctx.processInstanceId());
        return switch (source) {
            case "template" -> renderTemplate(tenant, entry,
                    templateField, variables);
            case "default" -> "title".equals(field)
                    ? model.name()
                    : "Notification " + model.name()
                            + " (" + ctx.event() + ")";
            default -> {
                String text = NotificationDefinitionService.text(entry,
                        field);
                yield renderer.render(text == null ? "" : text,
                        variables);
            }
        };
    }

    /** Renders a text template model (SLA bodyTemplateModel). */
    public String renderTemplateBody(String tenant, String templateKey,
                                     Map<String, Object> variables) {
        return renderTemplate(tenant, templateKey, variables);
    }

    private String renderTemplate(String tenant, JsonNode entry,
                                  String templateField,
                                  Map<String, Object> variables) {
        String templateKey = NotificationDefinitionService.text(entry,
                templateField);
        if (templateKey == null) {
            templateKey = NotificationDefinitionService.text(entry,
                    "templateKey");
        }
        if (templateKey == null) {
            throw NotificationDefinitionService.invalid(
                    "template source needs " + templateField
                            + " or templateKey");
        }
        return renderTemplate(tenant, templateKey, variables);
    }

    private String renderTemplate(String tenant, String templateKey,
                                  Map<String, Object> variables) {
        TemplateService.TemplateModel template =
                templates.findModel(tenant, templateKey);
        if (template == null) {
            throw new NotificationException(
                    NotificationModelConstants.ERR_NOT_FOUND, 404,
                    "Template model " + templateKey + " not found");
        }
        if (!TemplateConstants.TYPE_TEXT.equals(template.templateType())) {
            throw new NotificationException(
                    NotificationModelConstants.ERR_UNSUPPORTED_DELIVERY,
                    422, "Template " + templateKey
                            + " is a document template; notification "
                            + "email needs a text template");
        }
        var variation = templates.selectVariation(template, null, null);
        String text = new String(templates.variationBytes(variation),
                StandardCharsets.UTF_8);
        return documentRenderer.renderText(text, variables);
    }

    private void add(Set<String> users, String user) {
        if (user != null && !user.isBlank()) {
            users.add(user.trim());
        }
    }

    static List<String> strings(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                if (item.isString() && !item.asText().isBlank()) {
                    values.add(item.asText().trim());
                }
            }
        } else if (node != null && node.isString()
                && !node.asText().isBlank()) {
            values.add(node.asText().trim());
        }
        return values;
    }
}
