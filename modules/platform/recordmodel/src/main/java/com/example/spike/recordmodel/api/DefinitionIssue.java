package com.example.spike.recordmodel.api;

/** Một vấn đề validator định nghĩa: publish chặn ERROR, draft cảnh báo. */
public record DefinitionIssue(Severity severity, String field,
                              String errorCode, String message) {

    public enum Severity { ERROR, WARNING }
}
