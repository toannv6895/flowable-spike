package com.example.spike.modeling.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.List;

import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** Wave1b fresh findings: decision-ref naming + case-view gate. */
class CmmnWave1bDevFreshTest {

    private final ModelingAccessControl access = new ModelingAccessControl();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void designReadAloneCannotReadCaseRuntime() {
        var design = access.identity("u1", "t1", "access-design");
        assertThrows(ModelingException.class,
                () -> access.requireCaseRead(design));
        var modeling = access.identity("u1", "t1", "access-modeling");
        assertThrows(ModelingException.class,
                () -> access.requireCaseRead(modeling));
    }

    @Test
    void workInspectWriteAdminCanReadCaseRuntime() {
        for (String groups : List.of("access-work", "access-inspect",
                "access-modeling-write", "admin")) {
            access.requireCaseRead(access.identity("u1", "t1", groups));
        }
    }

    @Test
    void decisionReferencesReadEditorPropsAndXml() throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"sub1","type":"decisionTask",
                 "props":{"decisionKey":"armyNoSuchDecision"}}]}
                """);
        var definition = new ModelingDefinition("cmmn", "k", "K", 1, "t1",
                content,
                "<decisionTask flowable:decisionTableReferenceKey="
                        + "\"armyNoSuchDecision\"/>",
                Instant.now());
        assertEquals(List.of("armyNoSuchDecision"),
                CmmnRuntimeService.decisionReferences(definition));
    }

    @Test
    void decisionReferencesIgnoreOtherNodeTypes() throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"h1","type":"humanTask",
                 "props":{"decisionKey":"notADecision"}}]}
                """);
        var definition = new ModelingDefinition("cmmn", "k", "K", 1, "t1",
                content, null, Instant.now());
        assertEquals(List.of(),
                CmmnRuntimeService.decisionReferences(definition));
    }
}
