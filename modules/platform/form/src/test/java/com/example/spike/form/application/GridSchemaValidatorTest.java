package com.example.spike.form.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.dataobject.api.GridDataQuery;
import tools.jackson.databind.ObjectMapper;

/**
 * QA Q2 vong 4 root 3: batch/master-detail changed truong masked
 * echo "***" la preserve (khong loi), gia tri khac ke ca null/0
 * la blind-write bi chan o validator (instance service chan tiep
 * khi schema vang).
 */
class GridSchemaValidatorTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private GridDataQuery.Schema schema() {
        return new GridDataQuery.Schema("order", 1, List.of(
                new GridDataQuery.Field("code", "code", "string", true,
                        null, null, null, null, false, true, false,
                        true, true, true),
                new GridDataQuery.Field("amount", "amount", "decimal",
                        false, null, null, null, null, false, true,
                        false, false, false, true),
                new GridDataQuery.Field("salary", "salary", "decimal",
                        false, null, null, null, null, true, false,
                        false, false, false, false)));
    }

    private GridSchemaValidator validate(String data,
            Set<String> changed) throws Exception {
        var validator = new GridSchemaValidator();
        validator.validateRow(schema(), 0, 1L, mapper.readTree(data),
                changed, null);
        return validator;
    }

    @Test
    void echoMaskChangedIsAllowed() throws Exception {
        var validator = validate(
                "{\"code\":\"V-1\",\"amount\":101,"
                        + "\"salary\":\"***\"}",
                Set.of("amount", "salary"));
        assertThat(validator.hasErrors()).isFalse();
    }

    @Test
    void blindWriteChangedMaskedIsError() throws Exception {
        for (String salary : List.of("0", "null", "8101", "\"\"")) {
            var validator = validate(
                    "{\"code\":\"V-1\",\"amount\":101,\"salary\":"
                            + salary + "}",
                    Set.of("amount", "salary"));
            assertThat(validator.hasErrors())
                    .as("salary=%s", salary).isTrue();
        }
    }

    @Test
    void untouchedMaskedRawMergedIsAllowed() throws Exception {
        var validator = validate(
                "{\"code\":\"V-1\",\"amount\":101,"
                        + "\"salary\":8101}",
                Set.of("amount"));
        assertThat(validator.hasErrors()).isFalse();
    }
}
