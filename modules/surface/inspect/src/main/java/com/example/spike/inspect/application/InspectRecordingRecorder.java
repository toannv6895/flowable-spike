package com.example.spike.inspect.application;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.inspect.domain.InspectConstants;
import com.example.spike.inspect.infrastructure.persistence.InspectRecordingEntity;
import com.example.spike.inspect.infrastructure.persistence.InspectRecordingRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Append-only step capture for a RUNNING recording [docs
 * record-test; own-decision capture point]. Kept separate from
 * InspectRecordingService so InspectInstanceService can record its
 * write verbs without a dependency cycle
 * (recording service -> test service -> instance service).
 * A verb on an instance with no RUNNING recording records nothing:
 * no orphan steps. Capture failure never fails the verb itself;
 * the step ceiling is enforced by refusing further appends and
 * flagging the recording view (stepsTruncated).
 */
@Component
public class InspectRecordingRecorder {

    private final InspectRecordingRepository recordings;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public InspectRecordingRecorder(
            InspectRecordingRepository recordings) {
        this.recordings = recordings;
    }

    @Transactional
    public void append(String tenant, String type, String instanceId,
            String action, Map<String, Object> payload, String actor) {
        try {
            recordings.findByTenantIdAndTypeAndInstanceIdAndStatus(
                    tenant, type, instanceId,
                    InspectConstants.RECORDING_RUNNING)
                    .ifPresent(recording -> appendTo(recording,
                            action, payload, actor));
        } catch (RuntimeException ignored) {
            // Capture must never break the recorded verb; the
            // recording view shows what was actually captured.
        }
    }

    private void appendTo(InspectRecordingEntity recording,
            String action, Map<String, Object> payload, String actor) {
        ArrayNode steps = parseSteps(recording.getSteps());
        if (steps.size() >= InspectConstants.MAX_RECORDING_STEPS) {
            return;
        }
        ObjectNode step = steps.addObject();
        step.put("seq", steps.size());
        step.put("action", action);
        step.set("payload", objectMapper.valueToTree(
                payload == null ? Map.of() : new LinkedHashMap<>(payload)));
        step.put("at", Instant.now().toString());
        step.put("actor", actor);
        recording.setSteps(steps.toString());
        recordings.save(recording);
    }

    ArrayNode parseSteps(String json) {
        try {
            JsonNode node = json == null || json.isBlank()
                    ? null : objectMapper.readTree(json);
            return node != null && node.isArray()
                    ? (ArrayNode) node
                    : objectMapper.createArrayNode();
        } catch (RuntimeException e) {
            return objectMapper.createArrayNode();
        }
    }
}
