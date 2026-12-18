package com.example.spike.search.domain;

/** Search/Reports exception carrying a stable error code and status. */
public class SearchException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public SearchException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public static SearchException invalid(String message) {
        return new SearchException(SearchConstants.ERR_INVALID, 400,
                message);
    }

    public static SearchException notFound(String message) {
        return new SearchException(SearchConstants.ERR_NOT_FOUND, 404,
                message);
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

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }
}
