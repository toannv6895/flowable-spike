package com.example.spike.ledger.http;

/** Đường API ledger; hằng số một chỗ, controller không rải chuỗi. */
final class ApiPaths {

    static final String BASE = "/api/ledger";
    static final String BOOKS = "/books";
    static final String BOOK = "/books/{bookKey}";
    static final String ACCOUNTS = BOOK + "/accounts";
    static final String DIMENSIONS = BOOK + "/dimensions";
    static final String DIMENSION_VALUES =
            BOOK + "/dimensions/{dimensionKey}/values";
    static final String PERIODS = BOOK + "/periods";
    static final String PERIOD_TRANSITION =
            BOOK + "/periods/{periodKey}/transition";
    static final String PERIOD_EVENTS = BOOK + "/periods/{periodKey}/events";
    static final String TEMPLATES = BOOK + "/templates";
    static final String JOURNALS = BOOK + "/journals";
    static final String JOURNAL = BOOK + "/journals/{journalId}";
    static final String JOURNAL_REVERSE = JOURNAL + "/reverse";
    static final String TEMPLATE_POST =
            BOOK + "/templates/{templateKey}/post";
    static final String BALANCES = BOOK + "/balances";
    static final String TRIAL_BALANCE = BOOK + "/trial-balance";
    static final String RECONCILIATION = BOOK + "/reconciliation";
    static final String CHAIN_VERIFY = BOOK + "/chain/verify";
    static final String CLOSE_RUNS = BOOK + "/close-runs";
    static final String CLOSE_RUN_EXECUTE =
            BOOK + "/close-runs/{runKey}/execute";
    static final String CLOSE_RUNS_EXECUTE_DUE =
            BOOK + "/close-runs/execute-due";
    static final String DIMENSION_REPORT = BOOK + "/reports/dimension";
    static final String TEMPLATE_PACK_APPLY =
            "/template-packs/{packKey}/apply";

    private ApiPaths() {
    }
}
