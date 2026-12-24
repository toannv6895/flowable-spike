package com.example.spike.recordstore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;
import tools.jackson.databind.ObjectMapper;

/**
 * Hồi quy 3 blocker tích hợp GĐ6: (a) hình dạng grant controller
 * vs cổng, (b) AppendMovementStep trùng khoá {@code kind},
 * (c) FieldDef Jackson đánh rơi movement/rollup.
 */
class Gd6BlockerRoundTripTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static final String HTTP_GRANTS = """
            [{"subject":{"kind":"group","key":"sales"},
              "typeKey":"partner","operations":["read","export"],
              "rowPredicate":"{\\"op\\":\\"true\\"}",
              "fields":{"default":"read",
                        "overrides":{"costPrice":"hidden"}},
              "actions":["approve_document"]}]""";

    @Test
    void httpGrantShapeNormalizesToCanonicalGateShape() {
        List<DataGrant> grants = DataGrantJson.parse(
                mapper.readTree(HTTP_GRANTS), mapper);
        assertThat(grants).hasSize(1);
        DataGrant grant = grants.get(0);
        assertThat(grant.subjectKind())
                .isEqualTo(DataGrant.SubjectKind.GROUP);
        assertThat(grant.subjectKey()).isEqualTo("sales");
        assertThat(grant.operations()).containsExactlyInAnyOrder(
                Operation.READ, Operation.EXPORT);
        assertThat(grant.fieldDefault()).isEqualTo(FieldAccess.READ);
        assertThat(grant.fieldOverrides())
                .containsEntry("costPrice", FieldAccess.HIDDEN);
        // Lưu canonical rồi cổng đọc lại nguyên vẹn.
        String stored = DataGrantJson.toStoredJson(grants, mapper);
        assertThat(stored).contains("\"subjectKind\":\"GROUP\"");
        assertThat(DataGrantJson.parseStored(stored, mapper))
                .containsExactly(grant);
        // Builder đọc lại đúng hình dạng HTTP.
        var http = DataGrantJson.toHttp(grants, mapper);
        assertThat(http.get(0).path("subject").path("kind").asText())
                .isEqualTo("group");
        assertThat(http.get(0).path("fields").path("overrides")
                .path("costPrice").asText()).isEqualTo("hidden");
    }

    @Test
    void legacyHttpShapeAlreadyStoredStillParsesForGate() {
        List<DataGrant> grants = DataGrantJson.parseStored(
                HTTP_GRANTS, mapper);
        assertThat(grants.get(0).subjectKey()).isEqualTo("sales");
        assertThat(grants.get(0).operations())
                .contains(Operation.READ);
    }

    @Test
    void orgUnitSubjectIsRejectedExplicitly() {
        String grants = """
                [{"subject":{"kind":"orgUnit","key":"hn"},
                  "typeKey":"partner","operations":["read"]}]""";
        assertThatThrownBy(() -> DataGrantJson.parse(
                mapper.readTree(grants), mapper))
                .isInstanceOf(DataGrantJson.InvalidGrantException.class)
                .hasMessageContaining("orgUnit");
    }

    @Test
    void appendMovementStepRoundTripsMovementKind() {
        DataActionCommand.Step step =
                new DataActionCommand.Step.AppendMovementStep(
                        "receive", null, "self", "catalog_item", null,
                        null, null, null, Map.of(),
                        Map.of("onHand",
                                new DataActionCommand.FieldValue
                                        .Expression("$input.qty")),
                        new DataActionCommand.FieldValue.Literal("nhap"),
                        false, "OPENING");
        String json = mapper.writeValueAsString(step);
        assertThat(json).contains("\"kind\":\"appendMovement\"");
        assertThat(json).contains("\"movementKind\":\"OPENING\"");
        DataActionCommand.Step back = mapper.readValue(json,
                DataActionCommand.Step.class);
        assertThat(back).isEqualTo(step);
        assertThat(((DataActionCommand.Step.AppendMovementStep) back)
                .movementKind()).isEqualTo("OPENING");
    }

    @Test
    void sparseFieldDefJsonKeepsMovementAndRollup() {
        String json = """
                {"name":"onHand","kind":"SCALAR",
                 "movement":{"scale":3,"minBalance":"0",
                             "guard":"$balanceAfter >= 0"}}""";
        FieldDef field = mapper.readValue(json, FieldDef.class);
        assertThat(field.movement()).isNotNull();
        assertThat(field.movement().scale()).isEqualTo(3);
        assertThat(field.movement().minBalance()).isEqualTo("0");

        String rollupJson = """
                {"name":"total","kind":"SCALAR",
                 "rollup":{"sourceKind":"childCollection",
                           "sourceTypeKey":"document_line",
                           "childField":"lines","function":"sum",
                           "sourceField":"amount","scale":2}}""";
        FieldDef rollupField = mapper.readValue(rollupJson,
                FieldDef.class);
        assertThat(rollupField.rollup()).isNotNull();
        assertThat(rollupField.rollup().sourceField())
                .isEqualTo("amount");
        // Ghi ra đọc lại không mất.
        FieldDef back = mapper.readValue(
                mapper.writeValueAsString(field), FieldDef.class);
        assertThat(back.movement()).isEqualTo(field.movement());
    }
}
