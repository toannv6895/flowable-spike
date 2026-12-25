package com.example.spike.ledger.domain;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.example.spike.ledger.api.LedgerApi.JournalLineCmd;
import com.example.spike.ledger.api.LedgerApi.PeriodStatus;
import com.example.spike.ledger.api.LedgerApi.PostJournalCmd;
import com.example.spike.ledger.api.LedgerApi.Side;
import com.example.spike.ledger.api.LedgerException;

/**
 * Luật thuần của journal/kỳ: cân bằng theo từng currency (không
 * bù trừ chéo currency), số tiền dương thang tối đa 10, khoá định
 * danh an toàn, chuyển trạng thái kỳ hợp lệ. Không biết DB/HTTP.
 */
public final class JournalValidator {

    public static final Pattern KEY =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    public static final Pattern CURRENCY =
            Pattern.compile("[A-Z]{3}");
    public static final int MAX_LINES = 200;
    public static final int MAX_SCALE = 10;

    private JournalValidator() {
    }

    public static void requireKey(String value, String label) {
        if (value == null || !KEY.matcher(value).matches()) {
            throw LedgerException.validation(label + " không hợp lệ");
        }
    }

    public static void requireText(String value, String label, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw LedgerException.validation(label + " không hợp lệ");
        }
    }

    public static void validatePost(PostJournalCmd cmd) {
        if (cmd == null) {
            throw LedgerException.validation("Thiếu journal");
        }
        requireKey(cmd.idempotencyKey(), "Khoá idempotency");
        if (cmd.effectiveDate() == null) {
            throw LedgerException.validation("Thiếu ngày hiệu lực");
        }
        if (cmd.kind() != null
                && cmd.kind().name().equals("REVERSAL")) {
            throw LedgerException.validation(
                    "Reversal phải đi qua lệnh đảo journal");
        }
        if ((cmd.kind() != null
                && cmd.kind().name().equals("ADJUSTMENT"))
                && (cmd.reason() == null || cmd.reason().isBlank())) {
            throw LedgerException.validation(
                    "Journal điều chỉnh bắt buộc lý do");
        }
        validateLines(cmd.lines());
    }

    public static void validateLines(List<JournalLineCmd> lines) {
        if (lines == null || lines.size() < 2) {
            throw LedgerException.validation(
                    "Journal cần ít nhất hai chân");
        }
        if (lines.size() > MAX_LINES) {
            throw LedgerException.validation(
                    "Journal vượt quá " + MAX_LINES + " chân");
        }
        Map<String, BigDecimal> debit = new HashMap<>();
        Map<String, BigDecimal> credit = new HashMap<>();
        for (JournalLineCmd line : lines) {
            if (line == null) {
                throw LedgerException.validation("Chân journal trống");
            }
            requireKey(line.accountKey(), "Tài khoản");
            if (line.side() == null) {
                throw LedgerException.validation("Thiếu phía debit/credit");
            }
            if (line.amount() == null
                    || line.amount().signum() <= 0) {
                throw LedgerException.validation(
                        "Số tiền phải lớn hơn 0");
            }
            if (line.amount().stripTrailingZeros().scale() > MAX_SCALE) {
                throw LedgerException.validation(
                        "Số tiền vượt thang thập phân cho phép");
            }
            if (line.currency() == null
                    || !CURRENCY.matcher(line.currency()).matches()) {
                throw LedgerException.validation(
                        "Currency phải là mã 3 chữ hoa");
            }
            for (Map.Entry<String, String> dim
                    : line.dimensions().entrySet()) {
                requireKey(dim.getKey(), "Dimension");
                requireKey(dim.getValue(), "Giá trị dimension");
            }
            Map<String, BigDecimal> bucket = line.side() == Side.DEBIT
                    ? debit : credit;
            bucket.merge(line.currency(), line.amount(), BigDecimal::add);
        }
        for (String currency : debit.keySet()) {
            BigDecimal d = debit.get(currency);
            BigDecimal c = credit.getOrDefault(currency, BigDecimal.ZERO);
            if (d.compareTo(c) != 0) {
                throw new LedgerException(LedgerException.UNBALANCED, 422,
                        "Journal không cân bằng debit/credit cho "
                                + currency);
            }
        }
        for (String currency : credit.keySet()) {
            if (!debit.containsKey(currency)) {
                throw new LedgerException(LedgerException.UNBALANCED, 422,
                        "Journal không cân bằng debit/credit cho "
                                + currency);
            }
        }
    }

    /** OPEN→CLOSED→LOCKED; CLOSED→OPEN là reopen có kiểm soát; LOCKED là cuối. */
    public static void validateTransition(PeriodStatus from,
                                          PeriodStatus target,
                                          String reason) {
        if (from == null || target == null || from == target) {
            throw LedgerException.validation(
                    "Chuyển trạng thái kỳ không hợp lệ");
        }
        boolean allowed = (from == PeriodStatus.OPEN
                && target == PeriodStatus.CLOSED)
                || (from == PeriodStatus.CLOSED
                && target == PeriodStatus.LOCKED)
                || (from == PeriodStatus.CLOSED
                && target == PeriodStatus.OPEN);
        if (!allowed) {
            throw LedgerException.validation(
                    "Không thể chuyển kỳ từ " + from + " sang " + target);
        }
        if (target != PeriodStatus.CLOSED
                && (reason == null || reason.isBlank())) {
            throw LedgerException.validation(
                    "Khoá/mở lại kỳ bắt buộc lý do");
        }
    }
}
