package com.example.spike.report.api;

/**
 * One validation finding. {@code code} is stable for clients and tests,
 * {@code path} is a JSON path into the report definition and
 * {@code message} is user-facing Vietnamese without tenant data.
 */
public record ReportValidationError(String code, String path, String message) {
}
