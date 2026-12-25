package com.example.spike.ledger.infrastructure;

import java.math.BigDecimal;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.example.spike.ledger.api.LedgerApi;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Tiền ra JSON là chuỗi (không float phía client), vào JSON nhận
 * chuỗi hoặc số. Annotation nằm ở mixin infrastructure để
 * {@code ledger.api} không import framework (ratchet
 * frameworkApiLedger = 0).
 */
@Configuration
public class LedgerJacksonConfig {

    @Bean
    JsonMapperBuilderCustomizer ledgerMoneyAsString() {
        return builder -> builder
                .addMixIn(LedgerApi.JournalLineCmd.class, AmountMixin.class)
                .addMixIn(LedgerApi.JournalLineView.class, AmountMixin.class)
                .addMixIn(LedgerApi.TemplateLineCmd.class, FixedAmountMixin.class)
                .addMixIn(LedgerApi.PostFromTemplateCmd.class, AmountMixin.class)
                .addMixIn(LedgerApi.BalanceRow.class, BalanceRowMixin.class)
                .addMixIn(LedgerApi.TrialBalanceView.class, TrialBalanceMixin.class)
                .addMixIn(LedgerApi.ExpectedBalance.class, BalanceMixin.class)
                .addMixIn(LedgerApi.ReconciliationFinding.class, FindingMixin.class);
    }

    abstract static class AmountMixin {
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        abstract BigDecimal amount();
    }

    abstract static class FixedAmountMixin {
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        abstract BigDecimal fixedAmount();
    }

    abstract static class BalanceMixin {
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        abstract BigDecimal balance();
    }

    abstract static class BalanceRowMixin {
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        abstract BigDecimal debitTotal();

        @JsonFormat(shape = JsonFormat.Shape.STRING)
        abstract BigDecimal creditTotal();

        @JsonFormat(shape = JsonFormat.Shape.STRING)
        abstract BigDecimal balance();
    }

    abstract static class TrialBalanceMixin {
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        abstract Map<String, BigDecimal> netByCurrency();
    }

    abstract static class FindingMixin {
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        abstract BigDecimal expected();

        @JsonFormat(shape = JsonFormat.Shape.STRING)
        abstract BigDecimal actual();

        @JsonFormat(shape = JsonFormat.Shape.STRING)
        abstract BigDecimal diff();
    }
}
