package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Lát Page động ERP/kế toán (2026-12-25): Bảng cân đối phát sinh,
 * Sổ cái và Kho trong gói {@code accounting} chỉ dùng element
 * Page/Form/Grid/Report hiện có + binding bản ghi/hành động, không
 * UI miền cứng. Test ghim oracle số học của dataset mẫu: dư đầu kỳ
 * Nợ = Có, mỗi bút toán cân Nợ = Có, phát sinh và dư cuối kỳ suy ra
 * khớp từng tài khoản, giá trị tồn = số lượng oracle x đơn giá.
 */
class AccountingDynamicPageTemplateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String BASE = "/record-templates/accounting/";

    @Test
    void dynamicPagesUseOnlyExistingElementsAndBindings()
            throws Exception {
        JsonNode defs = readJson("definitions.json");
        Map<String, JsonNode> byKey = new HashMap<>();
        for (JsonNode definition : defs.get("definitions")) {
            byKey.put(text(definition, "key"), definition);
        }
        assertEquals("page", text(byKey.get("acctTrialBalancePage"),
                "modelType"));
        assertEquals("page", text(byKey.get("acctGeneralLedgerPage"),
                "modelType"));
        assertEquals("page", text(byKey.get("acctWarehousePage"),
                "modelType"));
        assertEquals("form", text(byKey.get("acctJournalForm"),
                "modelType"));

        Set<String> allowed = Set.of("heading", "text", "date",
                "hidden", "currency", "datatable", "scopeDetail",
                "masterDetail", "actionButton", "kpi", "chart", "list");
        Set<String> reportKeys = new HashSet<>();
        Set<String> actionKeys = new HashSet<>();
        for (String key : new String[] {"acctTrialBalancePage",
                "acctGeneralLedgerPage", "acctWarehousePage",
                "acctJournalForm"}) {
            JsonNode definition = byKey.get(key);
            assertNotNull(definition, key);
            for (JsonNode component : definition.get("schema")
                    .get("components")) {
                assertTrue(allowed.contains(text(component, "type")),
                        key + " element lạ: "
                                + text(component, "type"));
                if (component.hasNonNull("reportKey")) {
                    reportKeys.add(text(component, "reportKey"));
                }
                if (component.hasNonNull("actionKey")) {
                    actionKeys.add(text(component, "actionKey"));
                }
            }
        }
        assertEquals(Set.of("acct_trial_balance",
                "acct_general_ledger", "acct_stock_by_warehouse"),
                reportKeys);
        assertEquals(Set.of("acct_post_journal_entry",
                "acct_reverse_journal_entry",
                "acct_adjust_stock_balance"), actionKeys);
    }

    @Test
    void sampleDatasetMatchesAccountingOracle() throws Exception {
        JsonNode sample = readJson("sample.json");
        Map<String, BigDecimal> opening = new HashMap<>();
        BigDecimal openingDebit = BigDecimal.ZERO;
        BigDecimal openingCredit = BigDecimal.ZERO;
        Map<String, BigDecimal[]> movement = new HashMap<>();
        Map<String, BigDecimal> entryDebit = new HashMap<>();
        Map<String, BigDecimal> entryCredit = new HashMap<>();
        for (JsonNode row : sample) {
            String typeKey = text(row, "typeKey");
            JsonNode data = row.get("data");
            if ("acct_gl_account".equals(typeKey)) {
                BigDecimal debit = decimal(data, "openingDebit");
                BigDecimal credit = decimal(data, "openingCredit");
                opening.put(text(data, "code"),
                        debit.subtract(credit));
                openingDebit = openingDebit.add(debit);
                openingCredit = openingCredit.add(credit);
            } else if ("acct_journal_line".equals(typeKey)) {
                BigDecimal debit = decimal(data, "debit");
                BigDecimal credit = decimal(data, "credit");
                String account = text(data, "accountCode");
                BigDecimal[] totals = movement.computeIfAbsent(
                        account, k -> new BigDecimal[] {
                                BigDecimal.ZERO, BigDecimal.ZERO });
                totals[0] = totals[0].add(debit);
                totals[1] = totals[1].add(credit);
                String doc = text(data, "docCode");
                entryDebit.merge(doc, debit, BigDecimal::add);
                entryCredit.merge(doc, credit, BigDecimal::add);
                // Số dư luỹ kế mẫu = dư đầu + phát sinh tới dòng này
                // theo thứ tự mẫu; kiểm ở mức tài khoản bên dưới.
            }
        }
        // Oracle: dư đầu kỳ cân hai bên.
        assertEquals(new BigDecimal("1100000000"), openingDebit);
        assertEquals(openingDebit, openingCredit);
        // Mỗi bút toán mẫu cân Nợ = Có, tổng phát sinh 250 triệu.
        assertEquals(Set.of("JE-001", "JE-002", "JE-003"),
                entryDebit.keySet());
        BigDecimal totalMovement = BigDecimal.ZERO;
        for (String doc : entryDebit.keySet()) {
            assertEquals(entryDebit.get(doc), entryCredit.get(doc),
                    doc);
            totalMovement = totalMovement.add(entryDebit.get(doc));
        }
        assertEquals(new BigDecimal("250000000"), totalMovement);
        // Dư cuối kỳ oracle từng tài khoản (dương = dư Nợ).
        Map<String, BigDecimal> expectedClosing = Map.of(
                "111", new BigDecimal("150000000"),
                "112", new BigDecimal("420000000"),
                "131", new BigDecimal("150000000"),
                "156", new BigDecimal("420000000"),
                "331", new BigDecimal("-290000000"),
                "411", new BigDecimal("-850000000"));
        BigDecimal closingSum = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal> entry
                : expectedClosing.entrySet()) {
            BigDecimal[] totals = movement.getOrDefault(entry.getKey(),
                    new BigDecimal[] {BigDecimal.ZERO,
                            BigDecimal.ZERO});
            BigDecimal closing = opening.get(entry.getKey())
                    .add(totals[0]).subtract(totals[1]);
            assertEquals(entry.getValue(), closing, entry.getKey());
            closingSum = closingSum.add(closing);
        }
        assertEquals(0, closingSum.compareTo(BigDecimal.ZERO),
                "tổng dư cuối kỳ phải bằng 0");
    }

    @Test
    void stockSampleMatchesValueOracle() throws Exception {
        // Số lượng tồn là trường movement: mẫu chỉ gieo đơn giá,
        // số lượng oracle nạp bằng hành động điều chỉnh tồn.
        Map<String, BigDecimal> oracleQty = Map.of(
                "SP-A@KHO-HN", new BigDecimal("100"),
                "SP-B@KHO-HN", new BigDecimal("50"),
                "SP-A@KHO-HCM", new BigDecimal("25"));
        BigDecimal totalQty = BigDecimal.ZERO;
        BigDecimal totalValue = BigDecimal.ZERO;
        int rows = 0;
        for (JsonNode row : readJson("sample.json")) {
            if (!"acct_stock_balance".equals(text(row, "typeKey"))) {
                continue;
            }
            rows++;
            JsonNode data = row.get("data");
            BigDecimal qty = oracleQty.get(text(data, "code"));
            assertNotNull(qty, text(data, "code"));
            totalQty = totalQty.add(qty);
            totalValue = totalValue.add(
                    qty.multiply(decimal(data, "unitCost")));
        }
        assertEquals(3, rows);
        assertEquals(new BigDecimal("175"), totalQty);
        assertEquals(new BigDecimal("250000000"), totalValue);
    }

    private static BigDecimal decimal(JsonNode data, String field) {
        JsonNode value = data.get(field);
        return value == null || value.isNull() ? BigDecimal.ZERO
                : new BigDecimal(value.asText());
    }

    private JsonNode readJson(String name) throws Exception {
        try (InputStream in = getClass()
                .getResourceAsStream(BASE + name)) {
            assertNotNull(in, "thiếu resource " + BASE + name);
            return MAPPER.readTree(new String(in.readAllBytes(),
                    StandardCharsets.UTF_8));
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
