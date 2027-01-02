package com.example.spike.datasource.api;

/**
 * One queryable field. Only fields declared here may appear in
 * projection, filter, sort, groupBy or measures. A field with
 * {@code requiredPermission} is removed from results (and barred
 * from every query position) unless the actor holds it.
 */
public record FieldDescriptor(
        String key,
        String label,
        FieldType type,
        boolean filterable,
        boolean sortable,
        boolean groupable,
        boolean aggregatable,
        Masking masking,
        String requiredPermission) {

    public FieldDescriptor {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("field key is required");
        }
        label = label == null || label.isBlank() ? key : label;
        type = type == null ? FieldType.STRING : type;
        masking = masking == null ? Masking.NONE : masking;
    }

    public boolean sensitive() {
        return masking != Masking.NONE;
    }

    public static FieldDescriptor of(String key, String label, FieldType type) {
        return new FieldDescriptor(key, label, type, true, true, true,
                type == FieldType.NUMBER, Masking.NONE, null);
    }

    public static FieldDescriptor text(String key, String label) {
        return of(key, label, FieldType.STRING);
    }

    public static FieldDescriptor number(String key, String label) {
        return of(key, label, FieldType.NUMBER);
    }

    public static FieldDescriptor dateTime(String key, String label) {
        return of(key, label, FieldType.DATETIME);
    }

    /**
     * Masked in output unless the actor holds the unmask
     * permission; visibility stays governed by
     * {@code requiredPermission} alone.
     */
    /** Mask toan bo gia tri o output (truong sensitive/taint). */
    public FieldDescriptor fullMask() {
        return masked(Masking.FULL);
    }

    public FieldDescriptor masked(Masking value) {
        return new FieldDescriptor(key, label, type, false, false, false,
                false, value, requiredPermission);
    }

    public FieldDescriptor readOnly() {
        return new FieldDescriptor(key, label, type, filterable, sortable,
                groupable, false, masking, requiredPermission);
    }
}
