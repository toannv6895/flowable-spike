package com.example.spike.inspect.domain;

import com.example.spike.kernel.error.ApiException;

/** Inspect exception carrying a stable error code and HTTP status. */
public class InspectException extends ApiException {

    public InspectException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

    public static InspectException forbidden() {
        return new InspectException(InspectConstants.ERR_FORBIDDEN, 403,
                "Permission " + InspectConstants.PERMISSION_INSPECT + ", "
                        + InspectConstants.PERMISSION_DESIGN + " or "
                        + InspectConstants.PERMISSION_ADMIN + " is required");
    }

    /** Write verb attempted while the safety gate is off. */
    public static InspectException writeDisabled() {
        return new InspectException(InspectConstants.ERR_FORBIDDEN, 403,
                "Inspect write is disabled in this environment ("
                        + InspectConstants.WRITE_ENABLED_PROPERTY
                        + "=false)");
    }

    /** Read-only Inspect caller (e.g. access-design) tried to write. */
    public static InspectException writeForbidden() {
        return new InspectException(InspectConstants.ERR_FORBIDDEN, 403,
                "Permission " + InspectConstants.PERMISSION_INSPECT
                        + " or " + InspectConstants.PERMISSION_ADMIN
                        + " is required to write via Inspect");
    }

    public static InspectException notFound(String what) {
        return new InspectException(InspectConstants.ERR_NOT_FOUND, 404,
                what + " not found");
    }

    public static InspectException invalid(String message) {
        return new InspectException(InspectConstants.ERR_INVALID, 400, message);
    }

    public static InspectException conflict(String message) {
        return new InspectException(InspectConstants.ERR_CONFLICT, 409, message);
    }

    public static InspectException unsupported(String message) {
        return new InspectException(InspectConstants.ERR_UNSUPPORTED, 422, message);
    }

}
