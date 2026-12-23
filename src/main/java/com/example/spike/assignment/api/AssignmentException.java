package com.example.spike.assignment.api;

import com.example.spike.kernel.error.ApiException;

/** Assignment/authority failure carrying the HTTP status and stable code. */
public class AssignmentException extends ApiException {

    public AssignmentException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

    public static AssignmentException invalid(String message) {
        return new AssignmentException(ErrorCodes.INVALID, 400, message);
    }

    public static AssignmentException forbidden(String errorCode, String message) {
        return new AssignmentException(errorCode, 403, message);
    }

}
