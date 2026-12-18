package com.example.spike.action.domain;

/** Action module exception carrying a stable error code and status. */
public class ActionException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public ActionException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public static ActionException notFound(String key) {
        return new ActionException(ActionConstants.ERR_NOT_FOUND, 404,
                "Action model " + key + " not found");
    }

    public static ActionException invalid(String message) {
        return new ActionException(ActionConstants.ERR_INVALID, 400,
                message);
    }

    public static ActionException conflict(String message) {
        return new ActionException(ActionConstants.ERR_CONFLICT, 409,
                message);
    }

    public static ActionException forbidden(String message) {
        return new ActionException(ActionConstants.ERR_FORBIDDEN, 403,
                message);
    }

    public static ActionException unsupported(String botKey) {
        return new ActionException(
                ActionConstants.ERR_BOT_UNSUPPORTED, 422,
                "Action bot '" + botKey + "' has no registered handler; "
                        + "the action definition is stored but cannot "
                        + "execute yet");
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }
}
