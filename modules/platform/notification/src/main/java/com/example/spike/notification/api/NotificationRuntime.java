package com.example.spike.notification.api;

import java.util.List;
import java.util.Map;

/**
 * Notification model runtime (step 6c, DL-6-9): preview renders
 * without writing the queue, trigger queues matching entries
 * skipping unmet conditions with a reason. Consumer modules are
 * allowlisted in ArchitectureRatchetTest (sla, modeling).
 */
public interface NotificationRuntime {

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

    List<Outcome> preview(String tenant, String key, Context ctx);

    List<Outcome> trigger(String tenant, String key, Context ctx);

    /** Renders a text template model (SLA bodyTemplateModel). */
    String renderTemplateBody(String tenant, String templateKey,
                              Map<String, Object> variables);
}
