package com.example.spike.datasource.api;

/**
 * Offset paging with an opaque cursor alternative. Cursor wins
 * when present; it encodes the offset of the next page for
 * row-based sources and is provider-owned for pushdown sources.
 */
public record PageRequest(int offset, int limit, String cursor) {

    public PageRequest {
        offset = Math.max(0, offset);
        limit = limit <= 0 ? 50 : limit;
    }

    public static PageRequest of(int offset, int limit) {
        return new PageRequest(offset, limit, null);
    }

    public int effectiveOffset() {
        if (cursor == null || cursor.isBlank()) {
            return offset;
        }
        try {
            return Math.max(0, Integer.parseInt(cursor.trim()));
        } catch (NumberFormatException ex) {
            throw DataSourceException.invalid("Invalid page cursor");
        }
    }
}
