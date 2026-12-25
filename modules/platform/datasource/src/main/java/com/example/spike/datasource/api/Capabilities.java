package com.example.spike.datasource.api;

/** What a source can do; unsupported use is an explicit error. */
public record Capabilities(
        boolean filter,
        boolean sort,
        boolean page,
        boolean aggregate,
        boolean search,
        boolean pushdown) {

    public static Capabilities rows() {
        return new Capabilities(true, true, true, true, true, false);
    }

    public static Capabilities pushedDown() {
        return new Capabilities(true, true, true, true, true, true);
    }

    public static Capabilities lookupOnly() {
        return new Capabilities(true, true, true, false, true, false);
    }
}
