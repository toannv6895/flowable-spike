package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ErrorCodes;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.infrastructure.persistence.ModelingDefinitionEntity;
import com.example.spike.engineshared.infrastructure.persistence.ModelingDefinitionRepository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Step 7b cluster A: the engineshared.api contracts design/governance/
 * workspaceapp now consume delegate verbatim to the existing
 * services — same identity semantics, same deny exception, same
 * definition view, same reference-row order — and the vocabulary
 * values have exactly one source (api class, domain shell extends).
 */
class Step7bClusterAContractTest {

    @Test
    void engineAccessDelegatesIdentityAndGates() {
        EngineAccess access =
                new ModelingAccessControl();
        EngineAccess.Identity identity =
                access.identity(" alice ", "tenant-a",
                        "access-design, access-design,,admin");
        // Verbatim ModelingAccessControl parsing: user/tenant are NOT
        // trimmed (only blank -> null), groups are trimmed + deduped.
        assertEquals(" alice ", identity.userId());
        assertEquals("tenant-a", identity.effectiveTenant());
        assertEquals(Set.of("access-design", "admin"), identity.groups());
        assertTrue(identity.isAdmin());
        access.requireRead(identity);
        access.requireWrite(identity);
        access.requireCaseRead(identity);

        EngineAccess.Identity anonymous =
                access.identity(null, null, null);
        assertEquals(EngineDefaults.DEFAULT_TENANT,
                anonymous.effectiveTenant());
        assertEquals(EngineDefaults.SYSTEM_USER,
                anonymous.effectiveUser());
        // P0 DL-P0-03/04: header-derived identity is never dev/system.
        org.junit.jupiter.api.Assertions.assertFalse(anonymous.isDevMode());
        EngineException denied = assertThrows(EngineException.class,
                () -> access.requireRead(anonymous));
        assertEquals(403, denied.getStatus());
        assertEquals(com.example.spike.engineshared.api.ErrorCodes.FORBIDDEN,
                denied.getErrorCode());
    }

    @Test
    void definitionServiceConvertsViewAndReferenceRowsVerbatim() {
        Instant updated = Instant.parse("2026-12-23T00:00:00Z");
        EngineDefinition stored = new EngineDefinition("bpmn", "k1",
                "Name", 3, "tenant-a", null, "<xml/>", updated);
        ModelingDefinitionRepository repository =
                mock(ModelingDefinitionRepository.class);
        ModelingDefinitionService service =
                new ModelingDefinitionService(repository, null, null) {
                    @Override
                    public EngineDefinition getRequired(String tenantId,
                                                          String type,
                                                          String key) {
                        assertEquals("tenant-a", tenantId);
                        return stored;
                    }

                    @Override
                    public EngineDefinition save(String tenantId,
                                                   String type, String key,
                                                   String name,
                                                   tools.jackson.databind.JsonNode content,
                                                   String xml) {
                        return stored;
                    }
                };
        ModelingDefinitionEntity row2 = new ModelingDefinitionEntity(
                "tenant-a", "bpmn", "k1", "Name", 2, "{\"a\":1}",
                "<xml2/>", updated);
        ModelingDefinitionEntity row1 = new ModelingDefinitionEntity(
                "tenant-a", "bpmn", "k1", "Name", 1, "{\"a\":0}",
                "<xml1/>", updated);
        when(repository
                .findByTenantIdOrderByModelTypeAscDefinitionKeyAscVersionDesc(
                        "tenant-a"))
                .thenReturn(List.of(row2, row1));

        ModelingDefinitionService adapter = service;
        EngineDefinition view =
                adapter.getRequired("tenant-a", "bpmn", "k1");
        assertEquals(new EngineDefinition("bpmn", "k1", "Name", 3,
                "tenant-a", null, "<xml/>", updated), view);
        assertEquals(view, adapter.save("tenant-a", "bpmn", "k1",
                "Name", null, "<xml/>"));

        var rows = adapter.referenceRows("tenant-a");
        assertEquals(2, rows.size());
        assertEquals(2, rows.get(0).version());
        assertEquals("{\"a\":1}", rows.get(0).contentJson());
        assertEquals("<xml2/>", rows.get(0).xml());
        assertEquals(1, rows.get(1).version());
    }

    @Test
    void vocabularyHasOneSource() {
        // Domain shells deleted at 7d: the api vocabulary is the
        // only source, no subclass shell remains.
        assertSame(Object.class, EngineDefaults.class.getSuperclass());
        assertSame(Object.class,
                com.example.spike.engineshared.api.ErrorCodes.class
                        .getSuperclass());
        assertEquals("access-modeling",
                EngineDefaults.PERMISSION_ACCESS_MODELING);
        assertEquals("access-modeling-write",
                EngineDefaults.PERMISSION_ACCESS_MODELING_WRITE);
        assertEquals("MODELING_SECURITY_POLICY_FORBIDDEN",
                com.example.spike.engineshared.api.ErrorCodes
                        .SECURITY_POLICY_FORBIDDEN);
    }
}
