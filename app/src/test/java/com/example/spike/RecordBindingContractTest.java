package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormValidationServiceImpl;
import com.example.spike.page.application.PageDefinitionValidator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Field-first define (lát A2): element {@code record} tối thiểu,
 * field {@code recordBinding} trên element bảng/chi tiết/nút/link,
 * {@code valueSource} (tĩnh/biến/bản ghi/trường/biểu thức) và event
 * onBlur/onFocus/onClick validate lúc deploy trên cả Form và Page;
 * cấu hình thiếu/sai bị chặn fail-closed, definition cũ không có
 * các field này vẫn hợp lệ.
 */
class RecordBindingContractTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator formValidator =
            new FormDefinitionValidator();
    private final PageDefinitionValidator pageValidator =
            new PageDefinitionValidator(new FormValidationServiceImpl());

    private static final String FORM = """
            {"key":"recordForm","name":"Record","components":[
              {"id":"orderId","type":"text","variable":"orderId",
               "label":"Order",
               "validations":[{"type":"pattern","pattern":"^DH-[0-9]+$"}],
               "onBlur":[{"kind":"assign","targetVariable":"touched",
                 "expression":"true"}],
               "onFocus":[{"kind":"assign","targetVariable":"focused",
                 "expression":"true"}]},
              {"id":"total","type":"number","variable":"total",
               "label":"Total",
               "valueSource":{"kind":"recordField","typeKey":"order",
                 "recordIdVariable":"orderId","field":"total"}},
              {"id":"orders","type":"record","label":"Orders",
               "recordBinding":{"view":"list","typeKey":"order"}},
              {"id":"detail","type":"list","label":"Detail",
               "recordBinding":{"view":"detail","typeKey":"order",
                 "recordIdVariable":"orderId"}},
              {"id":"open","type":"button","label":"Open",
               "recordBinding":{"view":"balances","typeKey":"stock",
                 "recordId":"{{orderId}}"}},
              {"id":"report","type":"link","label":"Report",
               "href":"#/x",
               "recordBinding":{"view":"report","reportKey":"sales"}},
              {"id":"excel","type":"record","label":"Excel",
               "recordBinding":{"view":"excelExport","typeKey":"order"}}],
             "outcomes":[{"value":"save","label":"Save","primary":true}]}
            """;

    @Test
    void recordFieldsValidateOnFormAndPage() throws Exception {
        assertThat(formValidator.validate(mapper.readTree(FORM))).isEmpty();
        String page = FORM.replace("\"recordForm\"", "\"recordPage\"")
                .replace("],\n             \"outcomes\"",
                        ",{\"id\":\"grid\",\"type\":\"datatable\","
                        + "\"label\":\"Grid\",\"recordBinding\":"
                        + "{\"view\":\"list\",\"typeKey\":\"order\"}}],\n"
                        + "             \"outcomes\"");
        assertThat(pageValidator.validate(mapper.readTree(page))).isEmpty();
    }

    @Test
    void invalidRecordFieldsAreRejected() throws Exception {
        String[] invalid = {
            // record element without binding
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\"}",
            // binding view unknown
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"grid\",\"typeKey\":\"order\"}}",
            // detail without record id source
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"detail\",\"typeKey\":\"order\"}}",
            // report without reportKey
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"report\"}}",
            // valueSource recordField without field
            "{\"id\":\"t\",\"type\":\"number\",\"variable\":\"t\","
                + "\"valueSource\":{\"kind\":\"recordField\","
                + "\"typeKey\":\"order\",\"recordIdVariable\":\"orderId\"}}",
            // valueSource kind unknown
            "{\"id\":\"t\",\"type\":\"text\",\"variable\":\"t\","
                + "\"valueSource\":{\"kind\":\"sql\"}}",
            // onBlur action invalid kind
            "{\"id\":\"t\",\"type\":\"text\",\"variable\":\"t\","
                + "\"onBlur\":[{\"kind\":\"eval\"}]}",
        };
        for (String component : invalid) {
            String form = "{\"key\":\"badForm\",\"name\":\"Bad\","
                + "\"components\":[" + component + "],"
                + "\"outcomes\":[{\"value\":\"save\",\"primary\":true}]}";
            assertThat(formValidator.validate(mapper.readTree(form)))
                    .as(component)
                    .isNotEmpty();
        }
    }
}
