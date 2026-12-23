package com.example.spike.action.api;

import com.example.spike.kernel.error.ApiException;

/** Action module exception carrying a stable error code and status. */
public class ActionException extends ApiException {

    public ActionException(String errorCode, int status, String message) {
        super(errorCode, status, message);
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

}
