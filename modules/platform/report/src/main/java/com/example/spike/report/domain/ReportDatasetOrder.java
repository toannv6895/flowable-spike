package com.example.spike.report.domain;

/**
 * S8 deterministic-order vocabulary shared by the dataset
 * resolver (query sort) and the Jasper compiler (native
 * subdataset re-sort): both must break ties on the same
 * code-like field or Pageless and PDF order equal keys
 * differently.
 */
public final class ReportDatasetOrder {

    private ReportDatasetOrder() {
    }

    /** Code-like field name: itemCode, sku, maHang, soChungTu,
     *  businessKey, lineNo... A bare "ma"/"so"/"code" counts;
     *  ordinary words containing those letters do not. */
    public static boolean isCodeLike(String name) {
        return name != null && (name.matches(
                "(?i).*(code|sku|barcode|businesskey|externalid)$"
                        + "|.*(ma|so)(?-i:[_A-Z0-9]).*"
                        + "|.*[_](?i:ma|so)"
                        + "|.*(?-i:No|Key)$")
                || name.matches("(?i)(code|sku|ma|so|key|no)"));
    }
}
