package com.example.spike.recordstore.application;

/**
 * Trần governor của bề mặt template (GĐ6 §2): hằng số có tên, lỗi
 * vượt trần nêu rõ trần, không cắt lặng.
 */
public final class TemplateLimits {

    public static final int MAX_TYPES_PER_PACKAGE = 64;
    public static final int MAX_ACTIONS_PER_PACKAGE = 64;
    public static final int MAX_GRANTS_PER_PACKAGE = 256;
    public static final int MAX_SURFACE_ACCESS_PER_PACKAGE = 32;
    public static final int MAX_SURFACE_PERMISSIONS = 32;
    public static final int MAX_SAMPLE_ROWS_PER_PACKAGE = 500;
    public static final int MAX_CLONE_SUFFIX_LENGTH = 24;
    public static final int MAX_PERSONAS_PER_PACKAGE = 32;
    public static final int MAX_MODELS_PER_PACKAGE = 64;
    /** Claim cài đặt cũ hơn ngưỡng này coi như bỏ dở, được tiếp quản. */
    public static final long INSTALL_CLAIM_STALE_SECONDS = 600;

    private TemplateLimits() {
    }
}
