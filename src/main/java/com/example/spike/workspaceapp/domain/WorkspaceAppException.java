package com.example.spike.workspaceapp.domain;

import com.example.spike.kernel.error.ApiException;

/** Workspace App module exception carrying a stable error code and HTTP status. */
public class WorkspaceAppException extends ApiException {

    public WorkspaceAppException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

}
