package com.example.spike.datagraph.application;

/**
 * Giới hạn cứng chống DoS của datagraph. Tham số caller chỉ thu
 * hẹp thêm, không nới quá các trần này.
 */
public final class DataGraphLimits {

    public static final int MAX_DEPTH = 32;
    public static final int DEFAULT_DEPTH = 16;
    public static final int MAX_NODES_PER_EXPLOSION = 5_000;
    public static final int DEFAULT_NODES_PER_EXPLOSION = 1_000;
    public static final int MAX_NODES_PER_GRAPH = 20_000;
    public static final int MAX_EDGES_PER_VERSION = 2_000;
    public static final int MAX_VERSIONS_PER_GRAPH = 5_000;
    public static final int MAX_KEY_LENGTH = 128;
    public static final int MAX_LABEL_LENGTH = 512;
    public static final int MAX_ATTRIBUTES = 32;

    private DataGraphLimits() {
    }

    public static int clampDepth(Integer requested) {
        if (requested == null) {
            return DEFAULT_DEPTH;
        }
        return Math.max(0, Math.min(requested, MAX_DEPTH));
    }

    public static int clampNodes(Integer requested) {
        if (requested == null) {
            return DEFAULT_NODES_PER_EXPLOSION;
        }
        return Math.max(1,
                Math.min(requested, MAX_NODES_PER_EXPLOSION));
    }
}
