package com.example.spike.workspaceapp.domain;

/** Workspace App module exception carrying a stable error code and HTTP status. */
public class WorkspaceAppException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public WorkspaceAppException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }
}
