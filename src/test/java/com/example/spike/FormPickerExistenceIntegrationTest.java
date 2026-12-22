package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.application.FormSubmissionService;
import com.example.spike.form.domain.FormException;
import com.example.spike.masterdata.application.MasterDataService;
import com.example.spike.masterdata.domain.MasterDataCollection;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * W2-FORMPAGE-RUNTIME1-EXIST integration: real identity directory (seed
 * users/groups per tenant) and real master-data items behind
 * FormSubmissionService. Ghost and cross-tenant picker values are 422
 * pickerValueNotFound; existing values submit normally.
 */
@SpringBootTest
class FormPickerExistenceIntegrationTest {

    private static final String FORM_KEY = "pickerExistForm";

    @Autowired private FormDefinitionService definitionService;
    @Autowired private FormSubmissionService submissionService;
    @Autowired private MasterDataService masterDataService;

    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() throws Exception {
        // Identity seed (olivia/approvers, other-tenant-*) lives in the
        // default/other tenants; master data is seeded per tenant here.
        masterDataService.importCollection(new MasterDataCollection(
                "pickerProvinces", "Provinces", "default", 0, List.of(
                        new MasterDataCollection.Item("hn", "Ha Noi", "HN",
                                1, false, Map.of()),
                        new MasterDataCollection.Item("sg", "Sai Gon", "SG",
                                2, false, Map.of()))), "replace");
        definitionService.deploy("default", mapper.readTree("""
                {"key":"pickerExistForm","name":"Picker exist","components":[
                  {"id":"p","type":"person","variable":"assignee","required":true},
                  {"id":"g","type":"groupOfPeople","variable":"groups"},
                  {"id":"province","type":"select","variable":"province",
                   "datasource":{"type":"masterData",
                                 "collectionKey":"pickerProvinces"}}],
                 "outcomes":[{"value":"save","primary":true}]}"""));
    }

    private FormSubmissionService.Submission submit(String tenant, String variables)
            throws Exception {
        return submissionService.submit(tenant, FORM_KEY, "save",
                mapper.readTree(variables), "olivia",
                Set.of("access-forms"));
    }

    @Test
    void existingValuesSubmitAndGhostsAre422() throws Exception {
        var ok = submit("default",
                "{\"assignee\":\"olivia\",\"groups\":[\"approvers\"],"
                        + "\"province\":\"HN\"}");
        assertThat(ok.variables().get("assignee").asString())
                .isEqualTo("olivia");

        assertThatThrownBy(() -> submit("default",
                "{\"assignee\":\"no-such-user-xyz\"}"))
                .isInstanceOf(FormException.class)
                .satisfies(e -> {
                    FormException fe = (FormException) e;
                    assertThat(fe.getStatus()).isEqualTo(422);
                    assertThat(fe.getProblems()).anyMatch(p ->
                            p.problemId().equals("pickerValueNotFound")
                                    && p.variable().equals("assignee"));
                });

        // Cross-tenant user/group: indistinguishable from missing.
        assertThatThrownBy(() -> submit("default",
                "{\"assignee\":\"other-tenant-user\","
                        + "\"groups\":[\"other-tenant-group\"]}"))
                .isInstanceOf(FormException.class)
                .satisfies(e -> {
                    FormException fe = (FormException) e;
                    assertThat(fe.getProblems())
                            .filteredOn(p -> p.problemId()
                                    .equals("pickerValueNotFound"))
                            .hasSize(2);
                    assertThat(fe.getProblems().toString())
                            .doesNotContain("other-tenant");
                });

        assertThatThrownBy(() -> submit("default",
                "{\"assignee\":\"olivia\",\"province\":\"XX\"}"))
                .isInstanceOf(FormException.class)
                .satisfies(e -> assertThat(((FormException) e).getProblems())
                        .anyMatch(p -> p.problemId()
                                .equals("pickerValueNotFound")
                                && p.variable().equals("province")));
    }
}
