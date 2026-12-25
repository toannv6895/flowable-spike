package com.example.spike.ledger.domain;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.ledger.api.LedgerApi.JournalKind;
import com.example.spike.ledger.api.LedgerApi.JournalLineCmd;
import com.example.spike.ledger.api.LedgerApi.PeriodStatus;
import com.example.spike.ledger.api.LedgerApi.PostJournalCmd;
import com.example.spike.ledger.api.LedgerApi.Side;
import com.example.spike.ledger.api.LedgerException;

class JournalValidatorTest {

    private JournalLineCmd line(String account, Side side, String amount,
                                String currency) {
        return new JournalLineCmd(account, side, new BigDecimal(amount),
                currency, Map.of(), null);
    }

    @Test
    void multiLegMultiCurrencyBalancedPerCurrencyPasses() {
        assertThatCode(() -> JournalValidator.validateLines(List.of(
                line("cash", Side.DEBIT, "100.00", "VND"),
                line("fee", Side.DEBIT, "5", "VND"),
                line("revenue", Side.CREDIT, "105", "VND"),
                line("cash-usd", Side.DEBIT, "10", "USD"),
                line("revenue-usd", Side.CREDIT, "10.00", "USD"))))
                .doesNotThrowAnyException();
    }

    @Test
    void crossCurrencyNettingDoesNotBalance() {
        // Tổng debit = tổng credit nhưng lệch từng currency: vẫn chặn.
        assertThatThrownBy(() -> JournalValidator.validateLines(List.of(
                line("cash", Side.DEBIT, "100", "VND"),
                line("revenue", Side.CREDIT, "90", "VND"),
                line("cash-usd", Side.DEBIT, "10", "USD"),
                line("revenue-usd", Side.CREDIT, "20", "USD"))))
                .isInstanceOf(LedgerException.class)
                .hasMessageContaining("không cân bằng");
    }

    @Test
    void unbalancedZeroNegativeAndBadCurrencyRejected() {
        assertThatThrownBy(() -> JournalValidator.validateLines(List.of(
                line("cash", Side.DEBIT, "100", "VND"),
                line("revenue", Side.CREDIT, "99", "VND"))))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> JournalValidator.validateLines(List.of(
                line("cash", Side.DEBIT, "0", "VND"),
                line("revenue", Side.CREDIT, "0", "VND"))))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> JournalValidator.validateLines(List.of(
                line("cash", Side.DEBIT, "-5", "VND"),
                line("revenue", Side.CREDIT, "-5", "VND"))))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> JournalValidator.validateLines(List.of(
                line("cash", Side.DEBIT, "5", "vnd"),
                line("revenue", Side.CREDIT, "5", "vnd"))))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> JournalValidator.validateLines(List.of(
                line("cash", Side.DEBIT, "5", "VND"))))
                .isInstanceOf(LedgerException.class);
    }

    @Test
    void adjustmentNeedsReasonAndReversalKindNotPostableDirectly() {
        PostJournalCmd adjustment = new PostJournalCmd("k1",
                JournalKind.ADJUSTMENT, LocalDate.of(2026, 12, 1), null,
                null, null, null, null,
                List.of(line("cash", Side.DEBIT, "5", "VND"),
                        line("revenue", Side.CREDIT, "5", "VND")));
        assertThatThrownBy(() -> JournalValidator.validatePost(adjustment))
                .isInstanceOf(LedgerException.class)
                .hasMessageContaining("lý do");
        PostJournalCmd reversal = new PostJournalCmd("k2",
                JournalKind.REVERSAL, LocalDate.of(2026, 12, 1), null,
                null, null, null, "sai",
                List.of(line("cash", Side.DEBIT, "5", "VND"),
                        line("revenue", Side.CREDIT, "5", "VND")));
        assertThatThrownBy(() -> JournalValidator.validatePost(reversal))
                .isInstanceOf(LedgerException.class);
    }

    @Test
    void periodTransitionsAreControlled() {
        assertThatCode(() -> JournalValidator.validateTransition(
                PeriodStatus.OPEN, PeriodStatus.CLOSED, null))
                .doesNotThrowAnyException();
        assertThatCode(() -> JournalValidator.validateTransition(
                PeriodStatus.CLOSED, PeriodStatus.OPEN, "sửa sai"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> JournalValidator.validateTransition(
                PeriodStatus.CLOSED, PeriodStatus.OPEN, null))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> JournalValidator.validateTransition(
                PeriodStatus.OPEN, PeriodStatus.LOCKED, "khoá"))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> JournalValidator.validateTransition(
                PeriodStatus.LOCKED, PeriodStatus.OPEN, "mở lại"))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> JournalValidator.validateTransition(
                PeriodStatus.LOCKED, PeriodStatus.CLOSED, "x"))
                .isInstanceOf(LedgerException.class);
    }
}
