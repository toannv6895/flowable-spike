package com.example.spike.expression.api;

import java.util.List;
import java.util.Map;

/**
 * Định nghĩa dòng báo cáo theo mã số ổn định (vd B01-DN
 * {@code 100 = row(110)+row(120)+...}, {@code 270}/{@code 440} và
 * dòng control {@code row(270)-row(440)}). Core business-blind:
 * mã số/tài khoản là dữ liệu template, không hard-code kế toán.
 */
public record GridRowDef(String code, String parentCode, Kind kind,
                         Selector selector, GridFormulaDef formula,
                         String label) {

    public enum Kind { HEADING, SOURCE, FORMULA, TOTAL, CONTROL }

    /**
     * Chọn dữ liệu nguồn cho dòng source.
     *
     * @param source   ledgerBalance | journalLine
     * @param accounts mã tài khoản; hậu tố {@code *} = tiền tố
     *                 (vd {@code 11*} gồm 111, 112)
     * @param dimensionFilter lọc chiều bổ sung (field = giá trị)
     * @param sign     +1/-1 tường minh
     * @param measure  balance | debit | credit | net; null = theo cột
     */
    public record Selector(String source, List<String> accounts,
                           Map<String, String> dimensionFilter,
                           int sign, String measure) {
        public Selector {
            accounts = accounts == null ? List.of() : List.copyOf(accounts);
            dimensionFilter = dimensionFilter == null ? Map.of()
                    : Map.copyOf(dimensionFilter);
            sign = sign == 0 ? 1 : sign;
        }
    }
}
