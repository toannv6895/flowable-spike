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
    void richRecordFieldsValidateOnFormAndPage() throws Exception {
        String rich = """
            {"key":"richPage","name":"Rich","modelType":"page",
             "components":[
              {"id":"grid","type":"datatable","label":"Grid",
               "excelMode":"both",
               "events":{"onRowSelect":[{"kind":"reload",
                 "targetComponentId":"detail"}]},
               "recordBinding":{"view":"list","typeKey":"order",
                 "columns":[{"name":"code","label":{"vi":"Mã","en":"Code"},
                   "sortable":true,"filterable":true},
                  {"name":"total","cellType":"currency","sortable":true},
                  {"name":"status","cellType":"badge"}],
                 "searchFields":["code"],"selectionVariable":"selectedId",
                 "pageSize":20,"showTotal":true,"selectable":"single"}},
              {"id":"detail","type":"scopeDetail","label":"Detail",
               "recordBinding":{"view":"detail","typeKey":"order",
                 "recordIdVariable":"selectedId","mode":"view",
                 "fields":[{"name":"code","readOnly":true},
                   {"name":"total"}]}},
              {"id":"approve","type":"button","label":"Approve",
               "confirm":{"title":{"vi":"Duyệt","en":"Approve"},
                 "message":{"vi":"Chắc chắn?","en":"Sure?"}},
               "events":{"onActionDone":[{"kind":"reload",
                 "targetComponentId":"grid"}]},
               "recordBinding":{"view":"action","typeKey":"order",
                 "recordIdVariable":"selectedId",
                 "actionKey":"approve_order",
                 "inputs":[{"name":"qty","required":true,
                   "label":{"vi":"Số lượng","en":"Quantity"},
                   "validations":[{"type":"min","value":0}]}]}},
              {"id":"balance","type":"record","label":"Balance",
               "recordBinding":{"view":"balances","typeKey":"order",
                 "recordIdVariable":"selectedId","field":"onHand"}},
              {"id":"history","type":"list","label":"History",
               "recordBinding":{"view":"history","typeKey":"order",
                 "recordIdVariable":"selectedId","limit":50}},
              {"id":"total","type":"number","variable":"total",
               "label":"Total",
               "valueSource":{"kind":"recordField","typeKey":"order",
                 "recordIdVariable":"selectedId","field":"total",
                 "refreshOn":["rowSelect","actionDone","recordSaved"]}}],
             "outcomes":[]}
            """;
        assertThat(pageValidator.validate(mapper.readTree(rich))).isEmpty();
        // Form không nhận datatable/scopeDetail (page-only): cùng
        // binding giàu gắn trên record/list vẫn validate.
        assertThat(formValidator.validate(mapper.readTree(rich
                .replace("\"modelType\":\"page\"",
                        "\"modelType\":\"form\"")
                .replace("\"type\":\"datatable\"",
                        "\"type\":\"record\"")
                .replace("\"type\":\"scopeDetail\"",
                        "\"type\":\"list\"")))).isEmpty();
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
            // rich binding: unknown key rejected (no dead config)
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"list\","
                + "\"typeKey\":\"order\",\"colunms\":[]}}",
            // rich binding: selectable outside enum
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"list\","
                + "\"typeKey\":\"order\",\"selectable\":\"many\"}}",
            // rich binding: pageSize over cap
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"list\","
                + "\"typeKey\":\"order\",\"pageSize\":5000}}",
            // rich binding: column without field name
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"list\","
                + "\"typeKey\":\"order\",\"columns\":[{\"label\":\"X\"}]}}",
            // rich binding: detail mode outside enum
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"detail\","
                + "\"typeKey\":\"order\",\"recordIdVariable\":\"oid\","
                + "\"mode\":\"destroy\"}}",
            // rich binding: action input validation regex broken
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"action\","
                + "\"typeKey\":\"order\",\"recordIdVariable\":\"oid\","
                + "\"inputs\":[{\"name\":\"qty\",\"validations\":"
                + "[{\"type\":\"pattern\",\"pattern\":\"([\"}]}]}}",
            // excelMode outside enum / without binding
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"excelMode\":\"all\",\"recordBinding\":"
                + "{\"view\":\"list\",\"typeKey\":\"order\"}}",
            "{\"id\":\"r\",\"type\":\"datatable\",\"label\":\"R\","
                + "\"excelMode\":\"export\"}",
            // events unknown hook / reload without target
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"list\","
                + "\"typeKey\":\"order\"},\"events\":"
                + "{\"onHover\":[{\"kind\":\"reload\","
                + "\"targetComponentId\":\"x\"}]}}",
            "{\"id\":\"r\",\"type\":\"record\",\"label\":\"R\","
                + "\"recordBinding\":{\"view\":\"list\","
                + "\"typeKey\":\"order\"},\"events\":"
                + "{\"onRowSelect\":[{\"kind\":\"reload\"}]}}",
            // valueSource refreshOn unknown trigger / unknown key
            "{\"id\":\"t\",\"type\":\"number\",\"variable\":\"t\","
                + "\"valueSource\":{\"kind\":\"recordField\","
                + "\"typeKey\":\"order\",\"recordIdVariable\":\"oid\","
                + "\"field\":\"total\",\"refreshOn\":[\"hover\"]}}",
            "{\"id\":\"t\",\"type\":\"number\",\"variable\":\"t\","
                + "\"valueSource\":{\"kind\":\"static\",\"valeu\":1}}",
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
