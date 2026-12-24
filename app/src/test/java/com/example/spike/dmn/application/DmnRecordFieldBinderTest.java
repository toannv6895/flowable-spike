package com.example.spike.dmn.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.RecordPortException;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * Lát B2 field-first: DMN input sr:recordField nạp giá trị thật
 * theo tenant; thiếu recordId/bản ghi tenant khác/binding thiếu
 * field đều chặn evaluate fail-closed.
 */
class DmnRecordFieldBinderTest {

    private static final String XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"
              xmlns:sr="http://orchestrate.example/sr"
              id="defs" name="d" namespace="http://flowable.org/dmn">
              <decision id="approve" name="Duyệt">
                <decisionTable id="t" hitPolicy="FIRST">
                  <input id="in_amount" label="Số tiền">
                    <extensionElements>
                      <sr:recordField typeKey="order"
                        recordIdVariable="orderId" field="total"/>
                    </extensionElements>
                    <inputExpression id="in_amount_e" typeRef="number">
                      <text>amount</text>
                    </inputExpression>
                  </input>
                  <output id="out" name="approved" typeRef="boolean"/>
                  <rule id="r1">
                    <inputEntry id="r1i"><text>&gt; 100</text></inputEntry>
                    <outputEntry id="r1o"><text>true</text></outputEntry>
                  </rule>
                </decisionTable>
              </decision>
            </definitions>
            """;

    @Test
    void loadsRealFieldValueForTenant() {
        UUID orderId = UUID.randomUUID();
        Map<String, Object> bound = DmnRecordFieldBinder.bind(XML,
                "approve", "tenant-a",
                Map.of("orderId", orderId.toString(),
                        "amount", 1),
                (tenant, typeKey, recordId, field) -> {
                    assertEquals("tenant-a", tenant);
                    assertEquals("order", typeKey);
                    assertEquals(orderId, recordId);
                    assertEquals("total", field);
                    return new BigDecimal("250");
                });
        assertEquals(new BigDecimal("250"), bound.get("amount"));
    }

    @Test
    void missingRecordIdVariableFailsClosed() {
        assertThrows(EngineException.class, () ->
                DmnRecordFieldBinder.bind(XML, "approve",
                        "tenant-a", Map.of(),
                        (tenant, typeKey, recordId, field) -> 1));
    }

    @Test
    void otherTenantRecordFailsClosed() {
        assertThrows(EngineException.class, () ->
                DmnRecordFieldBinder.bind(XML, "approve",
                        "tenant-b",
                        Map.of("orderId",
                                UUID.randomUUID().toString()),
                        (tenant, typeKey, recordId, field) -> {
                            throw new RecordPortException(
                                    RecordPortException
                                            .RECORD_NOT_FOUND,
                                    "Record not found");
                        }));
    }

    @Test
    void incompleteBindingFailsClosed() {
        String xml = XML.replace(" field=\"total\"", "");
        assertThrows(EngineException.class, () ->
                DmnRecordFieldBinder.bind(xml, "approve",
                        "tenant-a",
                        Map.of("orderId",
                                UUID.randomUUID().toString()),
                        (tenant, typeKey, recordId, field) -> 1));
    }
}
