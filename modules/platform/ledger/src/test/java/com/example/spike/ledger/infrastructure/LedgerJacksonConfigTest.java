package com.example.spike.ledger.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.example.spike.ledger.api.LedgerApi;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class LedgerJacksonConfigTest {

    private final JsonMapper mapper = build();

    private static JsonMapper build() {
        JsonMapper.Builder builder = JsonMapper.builder();
        new LedgerJacksonConfig().ledgerMoneyAsString().customize(builder);
        return builder.build();
    }

    @Test
    void moneySerializesAsStringAndParsesBack() {
        LedgerApi.BalanceRow row = new LedgerApi.BalanceRow("cash", "VND",
                new BigDecimal("123456789012345678.90"), BigDecimal.ZERO,
                new BigDecimal("123456789012345678.90"), LedgerApi.Side.DEBIT,
                new BigDecimal("123456789012345678.90"), BigDecimal.ZERO,
                new BigDecimal("123456789012345678.90"));
        String json = mapper.writeValueAsString(row);
        assertTrue(json.contains("\"debitTotal\":\"123456789012345678.90\""), json);
        assertTrue(json.contains("\"balance\":\"123456789012345678.90\""), json);
        assertEquals(row, mapper.readValue(json, LedgerApi.BalanceRow.class));

        LedgerApi.TrialBalanceView trial = new LedgerApi.TrialBalanceView(
                "main", LocalDate.of(2026, 12, 25), null, List.of(row),
                Map.of("VND", new BigDecimal("0.00")), true, "VND",
                new BigDecimal("123456789012345678.90"), BigDecimal.ZERO);
        String trialJson = mapper.writeValueAsString(trial);
        assertTrue(trialJson.contains("\"VND\":\"0.00\""), trialJson);

        LedgerApi.JournalLineCmd line = mapper.readValue(
                "{\"accountKey\":\"cash\",\"side\":\"DEBIT\","
                        + "\"amount\":\"1000.50\",\"currency\":\"VND\","
                        + "\"dimensions\":{},\"memo\":null}",
                LedgerApi.JournalLineCmd.class);
        assertEquals(new BigDecimal("1000.50"), line.amount());
    }
}
