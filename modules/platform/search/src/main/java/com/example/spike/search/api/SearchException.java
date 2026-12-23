package com.example.spike.search.api;

import com.example.spike.kernel.error.ApiException;

/** Search/Reports exception carrying a stable error code and status. */
public class SearchException extends ApiException {

    public SearchException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

    public static SearchException invalid(String message) {
        return new SearchException(SearchConstants.ERR_INVALID, 400,
                message);
    }

    public static SearchException notFound(String message) {
        return new SearchException(SearchConstants.ERR_NOT_FOUND, 404,
                message);
    }

    /** Another node/request already holds the tenant index claim. */
    public static SearchException rebuildInProgress(String message) {
        return new SearchException(
                SearchConstants.ERR_REBUILD_IN_PROGRESS, 409, message);
    }

    public static SearchException reportInvalid(String message) {
        return new SearchException(
                SearchConstants.ERR_REPORT_INVALID, 400, message);
    }

    public static SearchException reportNotFound(String key) {
        return new SearchException(
                SearchConstants.ERR_REPORT_NOT_FOUND, 404,
                "Report " + key + " not found");
    }

}
